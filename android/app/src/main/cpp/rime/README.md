# libhexrime

JNI bridge to a statically linked librime (1.17.0) with its schema data in
`app/src/main/assets/rime`. The built library ships as
`app/src/main/jniLibs/arm64-v8a/libhexrime.so`; this folder keeps the bridge
sources and their CMake build for rebuilding it.

Adapted from [wmkeyboard](https://github.com/wasi-master/wmkeyboard)
(`native/librime-jni`, MIT; see `licenses/wmkeyboard-mit.txt`): package names
changed to `ly.anoma.hex.rime`, library renamed to `hexrime`.

## Inputs

- librime 1.17.0 source tree with pinned submodules under `deps/`:
  leveldb `99b3c03b3284f5886f9ef9a4ef703d57373e61be`,
  marisa-trie `3e87d53b78e15f2f43783d5e376561a8c9722051`,
  OpenCC `556ed22496d650bd0b13b6c163be9814637970ae`,
  yaml-cpp `2f86d13775d119edbb69af52e5f566fd65c6953b`.
- Boost 1.92.0 `-cmake` release headers (`BOOST_SRC` pointing at the unpacked
  tree).
- Android NDK 27.2.12479018 and CMake 3.22.1.

## Build (arm64-v8a)

```sh
cmake -S android/app/src/main/cpp/rime -B build-arm64 -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=<ndk>/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DRIME_SRC=<librime> -DBOOST_SRC=<boost> -DRIME_VERSION=1.17.0
cmake --build build-arm64 --target hexrime
llvm-strip --strip-unneeded -o android/app/src/main/jniLibs/arm64-v8a/libhexrime.so build-arm64/libhexrime.so
```

The library exports only the `Java_ly_anoma_hex_rime_RimeNative_*` JNI
functions (`jni.map`) and passes `app/src/main/cpp/check-imports.cmake`.
