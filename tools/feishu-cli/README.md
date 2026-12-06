# Lark CLI for AIOS

Use a dedicated checkout of https://github.com/larksuite/cli at 71f8b946f483575999994023b31453eddf8110e8 (MIT). Set LARK_CLI_ROOT to the checkout and ANDROID_NDK_ROOT to Android NDK r29. With Go on PATH, run python3 tools/feishu-cli/build.py. The script applies the AIOS Keystore overlay to that checkout. Copy .local/feishu-cli/libaios_lark_cli.so to android/codex-runtime/native/ before staging an APK or ROM.
