# Starling 0.9.4 简体中文适配 · v37

此目录是独立的 ARM64 构建入口。仓库根目录的 scripts/build.py 仍对应 0.9.3。在仓库根运行 `py -3.13 ports/0.9.4/scripts/build.py`。环境依照根目录 BUILDING.md 准备，使用 ANDROID_HOME、SMALI_HOME、STARLING_RUST。STARLING_OUTPUT 应指向新的输出目录。未设置 STARLING_KEYSTORE 时默认生成未签名包。签名材料单独管理，不放进仓库。

- 官方发布 [v0.9.4](https://github.com/starling-client/starling/releases/tag/v0.9.4)，源码参考提交 3cf55a429c71ea39875625da14b68be9862d769e。基于官方 ARM64 APK 进行适配，Java 组件和 Rust 显示层由本地源码构建。
- 本地 inputs/ 下使用 starling-0.9.4-arm64-v8a.apk，SHA-256 为 2bc0841f5cc6bba68a628d1676c8acf5dfcb728673b9b6c662c183cf49d45993。其余输入沿用原项目的 controls/、NotoSansSC-source.ttf、jre25-android-arm64.tar.xz、bedrock_touch.rs。输入目录已排除版本控制。
- scripts/fonts.py 校验官方主库，scripts/display.py、mod_compat.py、mirror.py、relay.py 均针对该文件。不要关闭构建断言或替换为其他 ABI。
- i18n/launcher.json 内 news| 前缀对应官方公告的标题、弹窗全文和长文单行。native/detail.rs 仅在匹配时排版译文。链接、日期和已读判断仍在官方代码中处理。
- store-093.txt 和 m093、d035、r35 对应现有存储及接口名称。官方 0.9.4 的 own_build 仍为 e8f7d1528fd3384287110e52b62f770e0bae0df6。后续升级须重新确认，不按版本字符串批量改名。
- 翻译包 v4 配套构建在原有 Starling 标题下显示「0.9.4 · 小白汉化版」。版本副标题仅影响该处排版，升级上游时一并核对 scripts/mod_compat.py 的 HEADER 和绘制位置。
- 从已发布的 v36 和翻译包 v3 升级。先在 QQ 频道发布配套 APK 和翻译包 v4，再上传本目录的 version.json（37）和 catalog-version.json（4）至 /starling/。见 [v37 测试交接](v37-测试交接.md)。下列 v36 开发构建的安装与发布说明仅供历史参考。

- v36「仅汉化版更新」构建关闭官方 APK 自动升级提示，保留汉化版和翻译包的更新检查。这次覆盖安装无需改动两份服务器版本文件。后续适配上游时复核 releaseBuild 与 poll_update_offer 的调用关系。详见[测试交接](仅汉化版更新-测试交接.md)。
- v36「Sunrise 设置修复」在游戏控件收集期间保留待上传字形，并在首次绘制选项页时预加载中文短标签。后续升级须重新核对 scripts/settings_glyphs.py 中的 Font、HudAtlas、OptionsUi 布局及字形上传路径。详见[缺字测试交接](Sunrise设置修复-测试交接.md)。
- v36「模组版本选择」要求在启动器模组目录里选定版本并确认，再交给原安装器。scripts/mod_compat.py 与 native/mod_compat.rs 负责读取目录、过滤和回传原始行号。android/ModCompat.java 连接查询与确认流程，ModPolicy.java 排序，ModVersionDialog.java 绘制窗口。跨版本移植时检查 Kind、newest 返回值和原生编译索引调用位置。详见[选版测试交接](模组版本选择-测试交接.md)。
