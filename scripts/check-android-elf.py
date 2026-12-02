import argparse
import struct
from zipfile import ZIP_STORED, ZipFile


PAGE_SIZE = 16_384
ELF_MACHINES = {"arm64-v8a": 183, "x86_64": 62}


def verify_library(binary: bytes, machine: int) -> None:
    if len(binary) < 64 or binary[:6] != b"\x7fELF\x02\x01":
        raise ValueError("Expected a 64-bit little-endian ELF library")
    if struct.unpack_from("<H", binary, 18)[0] != machine:
        raise ValueError("ELF machine does not match the APK ABI")
    table = struct.unpack_from("<Q", binary, 32)[0]
    entry_size, entries = struct.unpack_from("<HH", binary, 54)
    if entry_size < 56 or not entries or table + entry_size * entries > len(binary):
        raise ValueError("Invalid program header table")
    loads = 0
    for index in range(entries):
        kind, _, offset, address, _, _, _, align = struct.unpack_from("<IIQQQQQQ", binary, table + index * entry_size)
        if kind == 1:
            loads += 1
            if align < PAGE_SIZE or (offset - address) % PAGE_SIZE:
                raise ValueError("ELF LOAD segment is not aligned for 16 KiB pages")
    if loads == 0:
        raise ValueError("ELF library has no LOAD segments")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk")
    parser.add_argument("abi", choices=ELF_MACHINES)
    args = parser.parse_args()
    with ZipFile(args.apk) as archive:
        libraries = [item for item in archive.infolist() if item.filename.startswith("lib/") and item.filename.endswith(".so")]
        if not {"libvlc.so", "libvlcjni.so"} <= {item.filename.rsplit("/", 1)[-1] for item in libraries}:
            raise SystemExit("APK is missing libVLC runtime libraries")
        for item in libraries:
            if not item.filename.startswith(f"lib/{args.abi}/") or item.compress_type != ZIP_STORED:
                raise SystemExit(f"Unexpected ABI or compressed native library: {item.filename}")
            try:
                verify_library(archive.read(item), ELF_MACHINES[args.abi])
            except ValueError as error:
                raise SystemExit(f"{item.filename}: {error}") from error
    print(f"{args.abi}: verified {len(libraries)} ELF libraries")


if __name__ == "__main__":
    main()
