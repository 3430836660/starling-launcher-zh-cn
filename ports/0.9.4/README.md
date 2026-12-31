# Starling 0.9.4 简体中文适配 · v36

此目录是独立的 ARM64 构建入口。仓库根目录的 scripts/build.py 仍对应 0.9.3。在仓库根运行 `py -3.13 ports/0.9.4/scripts/build.py`。环境依照根目录 BUILDING.md 准备，使用 ANDROID_HOME、SMALI_HOME、STARLING_RUST。STARLING_OUTPUT 应指向新的输出目录。未设置 STARLING_KEYSTORE 时默认生成未签名包。签名材料单独管理，不放进仓库。

- 官方发布 [v0.9.4](https://github.com/starling-client/starling/releases/tag/v0.9.4)，源码参考提交 3cf55a429c71ea39875625da14b68be9862d769e。基于官方 ARM64 APK 进行适配，Java 组件和 Rust 显示层由本地源码构建。
- 本地 inputs/ 下使用 starling-0.9.4-arm64-v8a.apk，SHA-256 为 2bc0841f5cc6bba68a628d1676c8acf5dfcb728673b9b6c662c183cf49d45993。其余输入沿用原项目的 controls/、NotoSansSC-source.ttf、jre25-android-arm64.tar.xz、bedrock_touch.rs。输入目录已排除版本控制。
- scripts/fonts.py 校验官方主库，scripts/display.py、mod_compat.py、mirror.py、relay.py 均针对该文件。不要关闭构建断言或替换为其他 ABI。
- i18n/launcher.json 内 news| 前缀对应官方公告的标题、弹窗全文和长文单行。native/detail.rs 仅在匹配时排版译文。链接、日期和已读判断仍在官方代码中处理。
- store-093.txt 和 m093、d035、r35 对应现有存储及接口名称。官方 0.9.4 的 own_build 仍为 e8f7d1528fd3384287110e52b62f770e0bae0df6。后续升级须重新确认，不按版本字符串批量改名。
- 发布时先将 APK 和翻译包 v3 放到 QQ 频道，再将本目录 version.json 上传到 /starling/version.json。保留现有 catalog-version.json。测试边界见同目录《测试交接.md》。
