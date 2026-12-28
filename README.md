# Starling 启动器 · 第三方简体中文版

**Starling 0.9.3** · 汉化修订 **v29** · Android **arm64-v8a**

这是面向《我的世界》Java 版玩家的 Starling 启动器汉化工程。保留上游的模组、资源包和光影管理功能，补充简体中文界面，并为首次准备游戏提供本地 Java 25 运行环境。

[构建指南](BUILDING.md) · [界面词表](i18n/launcher.json) · [上游项目](https://github.com/starling-client/starling/tree/v0.9.3) · [汉化参考](https://github.com/wenrongxx/starling-zh-cn)

## v29 改动

- 用同一份词表测量、裁剪和绘制文字，减少短按钮截断、汉字缺失及英文残尾。
- 翻译启动器导航、模组搜索、内容库、皮肤与披风、设置和准备游戏界面。动态计数保留原数字。
- 优先保留设备上已有的 Java 环境。首次安装可从 APK 解压 OpenJDK 25，原下载流程仍可作为后备。
- 启动时检查汉化更新，远端版本号高于本地版本号才提示。用户可以稍后再更新。

## 从哪里开始

| 路径 | 用途 |
| --- | --- |
| [i18n/](i18n/) | 启动器、Android、平台和游戏内语言资源 |
| [native/launcher_zh.rs](native/launcher_zh.rs) | Rust 文本查找、计数和进度显示 |
| [android/](android/) | 语言迁移、运行环境准备与更新提醒 |
| [scripts/](scripts/) | 资源处理、字体、Rust 编译和 APK 打包 |
| [tests/](tests/) | 词表、构建产物与 Java 解压验证 |
| [licenses/](licenses/) | 第三方许可和来源说明 |

## 验证状态

原 v29 ARM64 包已在 MuMu 中检查首页、模组、资源包、光影、内容库、皮肤和设置。部分动态提示仍可能显示英文。x86_64 模拟器运行 ARM64 版时，准备游戏可能停在“正在启动 Java”。已验证运行包解压，尚未验证完整进入游戏。

仓库提供汉化层源码和打包工具。构建以指定版本的官方 APK 为输入。仓库不含游戏本体、玩家数据、签名密钥或预编译安装包。

## 来源与致谢

本项目为第三方汉化，与 Mojang、Microsoft 和 Starling 官方无隶属关系。感谢 Starling 和 Sunrise 开发者，以及 [wenrongxx 的简体中文项目](https://github.com/wenrongxx/starling-zh-cn/tree/9ba1f0c0f36633b625ddd73a4af985d0c07913c4)。

参考汉化词表的上游声明为 [AGPL-3.0-or-later](licenses/LICENSE)。其他组件的来源和许可见 [说明](licenses/ATTRIBUTION.txt)、[MIT](licenses/LICENSE-MIT.txt)、[字体 OFL](licenses/OFL.txt) 和 [OpenJDK 声明](licenses/jre25/NOTICE-JRE25.txt)。
