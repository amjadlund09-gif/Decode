# ELF Capstone JNI wrapper

This directory keeps the tiny JNI wrapper used to expose Capstone's ARM64/ARM32
disassembler to the Decode app. The Android binaries are shipped prebuilt in
`app/src/main/jniLibs/` so the project does not require the NDK at build time.

- `elf_capstone.cpp` – JNI bridge (`ElfDisassembler.nativeDisassemble`).
- `CMakeLists.txt` – original build recipe; expects Capstone static libraries
  under `capstone/<abi>/libcapstone.a` and headers under `capstone/include`.
- Capstone is BSD-licensed; see `LICENSE-Capstone.txt`.

The app uses the prebuilt `libelf_capstone.so` for `arm64-v8a` and `armeabi-v7a`.
