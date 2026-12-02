package com.dotplayer.demo.desktop

import com.dotplayer.demo.SmbLocation
import com.dotplayer.demo.SmbLogin
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64

private const val RESOURCETYPE_DISK = 1
private const val CONNECT_TEMPORARY = 0x4
private const val CRYPTPROTECT_UI_FORBIDDEN = 0x1

private fun SmbLocation.windowsShare(): String {
    val server = if (':' in host) host.replace(':', '-') + ".ipv6-literal.net" else host
    return "\\\\$server\\$share"
}

internal fun SmbLocation.windowsFolder(): File =
    if (folders.isEmpty()) File(windowsShare()) else File(windowsShare(), folders.joinToString("\\"))

internal fun File.smbLocation(): SmbLocation? =
    path.takeIf { it.startsWith("\\\\") }?.let(SmbLocation::parse)

internal object WindowsSmb {
    private val mpr by lazy { Native.load("Mpr", WindowsNetwork::class.java) }

    fun connect(location: SmbLocation, login: SmbLogin?): String? {
        if (login == null) return null
        val resource = NetResource().apply {
            type = RESOURCETYPE_DISK
            remoteName = WString(location.windowsShare())
        }
        return when (mpr.WNetAddConnection2W(resource, WString(login.password), WString(login.account), CONNECT_TEMPORARY)) {
            0 -> null
            5, 86, 1326 -> "SMB 登录失败，请检查账号、密码和共享权限。"
            1219 -> "Windows 已用其他账号连接此服务器。请使用现有的 Windows 凭据。"
            else -> "无法连接 SMB 共享，请检查地址和网络。"
        }
    }

    fun encrypt(shareKey: String, login: SmbLogin): String =
        WindowsSecrets.seal(shareKey, JSONObject().put("account", login.account).put("password", login.password).toString())

    fun decrypt(shareKey: String, stored: String): SmbLogin {
        try {
            val json = JSONObject(WindowsSecrets.open(shareKey, stored))
            return SmbLogin(json.getString("account"), json.getString("password"))
        } catch (_: org.json.JSONException) {
            throw IOException("无法读取 SMB 凭据。")
        }
    }

    fun canList(folder: File): Boolean = try {
        Files.newDirectoryStream(folder.toPath()).close()
        true
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal object WindowsSecrets {
    private val crypt by lazy { Native.load("Crypt32", WindowsCredentials::class.java) }
    private val kernel by lazy { Native.load("Kernel32", WindowsLocalMemory::class.java) }

    fun seal(scope: String, text: String): String {
        val input = text.toByteArray()
        return try {
            Base64.getEncoder().encodeToString(transform(scope, input, protect = true))
        } finally {
            input.fill(0)
        }
    }

    fun open(scope: String, stored: String): String {
        val data = try { Base64.getDecoder().decode(stored) } catch (_: IllegalArgumentException) {
            throw IOException("无法读取加密凭据。")
        }
        val decoded = transform(scope, data, protect = false)
        return try { decoded.toString(Charsets.UTF_8) } finally { decoded.fill(0) }
    }

    private fun transform(scopeName: String, data: ByteArray, protect: Boolean): ByteArray {
        val salt = scopeName.toByteArray()
        Memory(data.size.toLong().coerceAtLeast(1)).use { input ->
            Memory(salt.size.toLong()).use { entropy ->
                input.write(0, data, 0, data.size)
                entropy.write(0, salt, 0, salt.size)
                val source = DataBlob(data.size, input)
                val scope = DataBlob(salt.size, entropy)
                val result = DataBlob()
                try {
                    val success = if (protect) crypt.CryptProtectData(source, null, scope, null, null, CRYPTPROTECT_UI_FORBIDDEN, result)
                        else crypt.CryptUnprotectData(source, null, scope, null, null, CRYPTPROTECT_UI_FORBIDDEN, result)
                    val output = result.data
                    if (!success || (result.size > 0 && output == null) || result.size < 0) throw IOException("无法访问 Windows 加密凭据。")
                    if (result.size == 0) return byteArrayOf()
                    requireNotNull(output)
                    return output.getByteArray(0, result.size)
                } finally {
                    result.data?.let { output ->
                        if (!protect) output.clear(result.size.toLong())
                        kernel.LocalFree(output)
                    }
                    input.clear()
                }
            }
        }
    }
}

@Structure.FieldOrder("scope", "type", "displayType", "usage", "localName", "remoteName", "comment", "provider")
internal class NetResource : Structure() {
    @JvmField var scope = 0
    @JvmField var type = 0
    @JvmField var displayType = 0
    @JvmField var usage = 0
    @JvmField var localName: WString? = null
    @JvmField var remoteName: WString? = null
    @JvmField var comment: WString? = null
    @JvmField var provider: WString? = null
}

@Structure.FieldOrder("size", "data")
internal class DataBlob(@JvmField var size: Int = 0, @JvmField var data: Pointer? = null) : Structure()

internal interface WindowsNetwork : StdCallLibrary {
    fun WNetAddConnection2W(resource: NetResource, password: WString, user: WString, flags: Int): Int
}

internal interface WindowsCredentials : StdCallLibrary {
    fun CryptProtectData(input: DataBlob, description: WString?, entropy: DataBlob, reserved: Pointer?,
        prompt: Pointer?, flags: Int, output: DataBlob): Boolean

    fun CryptUnprotectData(input: DataBlob, description: PointerByReference?, entropy: DataBlob, reserved: Pointer?,
        prompt: Pointer?, flags: Int, output: DataBlob): Boolean
}

internal interface WindowsLocalMemory : StdCallLibrary {
    fun LocalFree(memory: Pointer): Pointer?
}
