# Third-party sources

## APKEditor (REAndroid)

Reference copy of the APKEditor source taken from `APKEditor-master.zip` (`src/` + `README.md` + `LICENSE`).
It is NOT compiled as part of the Android app. Its runtime library `ARSCLib.jar` is bundled at
`app/libs/arsclib.jar` and used from `com.decode.app.engine.reandroid.ReAndroidEngine`.

Source used as reference:
- `Builder.java` / `Decompiler.java` for `ApkModuleXmlEncoder` / `ApkModuleXmlDecoder` flow
- `SmaliCompiler.java` / `SmaliUtil.java` for the `smali/classes*` directory convention

License: Apache 2.0 (see `APKEditor/LICENSE`).
