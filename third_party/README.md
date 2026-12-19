# Third-party sources

## APKEditor (REAndroid)

Reference copy of the APKEditor source taken from `APKEditor-master.zip` (`src/` + `README.md` + `LICENSE`).
It is NOT compiled as part of the Android app. Its runtime library `ARSCLib.jar` is bundled at
`app/libs/arsclib.jar` and used from `com.decode.app.engine.reandroid.ReAndroidEngine`.

Source used as reference:
- `Builder.java` / `Decompiler.java` for `ApkModuleXmlEncoder` / `ApkModuleXmlDecoder` flow
- `SmaliCompiler.java` / `SmaliUtil.java` for the `smali/classes*` directory convention

License: Apache 2.0 (see `APKEditor/LICENSE`).

## Capstone / ELF JNI

`ElfCapstoneJNI/` holds the source of the small JNI bridge used by
`com.decode.app.engine.elf.ElfDisassembler`. The compiled `libelf_capstone.so`
for `arm64-v8a` and `armeabi-v7a` is shipped in `app/src/main/jniLibs/` so no
NDK is needed to build the app. Capstone is BSD 3-Clause (see
`ElfCapstoneJNI/LICENSE-Capstone.txt`).
