# 在 Windows 上构建 Starling 0.9.4 汉化 v37

从仓库根目录运行下列命令。当前版本的工作目录是 `ports/0.9.4`，根目录的 `scripts/build.py` 留给 0.9.3。不要跨版本混用 APK、原生库或偏移表。

## 1. 工具

使用 Python 3.13、JDK 17、Android SDK Platform 35 与 Build Tools 35.0.0、Rust stable（Windows x86_64 MSVC）和 aarch64-linux-android 目标。将 java 和 javac 加入 PATH。

准备 [smali 和 baksmali 2.5.2](https://github.com/JesusFreke/smali/releases/tag/v2.5.2) 以及运行依赖。SMALI_HOME 指向装有这些 JAR 的目录。可以使用 Maven 的 dependency:copy-dependencies 获取 org.smali:smali:2.5.2 与 org.smali:baksmali:2.5.2 的传递依赖。

```powershell
py -3.13 -m pip install -r requirements.txt
rustup target add aarch64-linux-android
$env:STARLING_RUST = rustc --print sysroot
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:SMALI_HOME = "$PWD\inputs\smali"
```

## 2. 准备输入文件

在 `ports/0.9.4/inputs/` 下放入以下文件。此目录已排除版本控制。

| 本地文件名 | 来源 |
| --- | --- |
| starling-0.9.4-arm64-v8a.apk | [官方 v0.9.4](https://github.com/starling-client/starling/releases/tag/v0.9.4) |
| jre25-android-arm64.tar.xz | [AngelAuraMC OpenJDK 25](https://github.com/AngelAuraMC/angelauramc-openjdk-build/releases/tag/download_jre25) |
| NotoSansSC-source.ttf | [Noto Sans SC](https://github.com/google/fonts/tree/main/ofl/notosanssc) 的静态简体中文 TTF，重命名为左侧文件名 |
| bedrock_touch.rs | [Starling 0.9.4 触控图标定义](https://github.com/starling-client/starling/blob/v0.9.4/crates/sunrise-client/src/bedrock_touch.rs) |

v37 构建所用字体 SHA-256 为 `af08db57389a5c07c664c731fbe204949f0abce3256f95fda378576160df25c5`。其他版本的字形和排版可能不同，构建时会检查启动器词表的字形覆盖。

## 3. 构建 APK

```powershell
py -3.13 ports/0.9.4/scripts/build.py
```

首次构建会调用 curl.exe 从 [Mojang 的固定版本](https://github.com/Mojang/bedrock-samples/tree/46ba6ea985fb5a92d79a9419198f10dda14c199d) 获取默认控件资源和 [许可文件](https://github.com/Mojang/bedrock-samples/blob/46ba6ea985fb5a92d79a9419198f10dda14c199d/LICENSE.md)。脚本从官方 APK 读取清单，按长度和 SHA-256 校验每个文件。通过校验的文件缓存到 ports/0.9.4/inputs/controls/，后续构建可以离线复用。

第二套按钮复用已下载的文件，并按官方 APK 的第二份清单再次校验 Git 对象摘要。构建时通过 JDK 运行 ports/0.9.4/scripts/BuildTouch.java，生成普通和按下两种状态的图标。相关声明见 ports/0.9.4/licenses/SUNRISE.txt。

默认输出为 `ports/0.9.4/dist/Starling-0.9.4-zh-v37-unsigned.apk`。已有同名文件时构建会停止，可设置 `STARLING_OUTPUT` 指向新目录。构建脚本校验官方 APK、主库和 Java 运行包的摘要。请勿添加 Python 的 `-O` 参数。

未签名的 APK 不能直接安装。可在构建前将 `STARLING_KEYSTORE` 指向自己的密钥库，由 apksigner 交互读取密码。自行签名的包无法覆盖证书不同的已安装版本。请勿将签名材料或密码提交到 Git。

## 4. 维护 v37

- 编辑 `ports/0.9.4/i18n/launcher.json` 维护界面词表。动态提示见 `ports/0.9.4/native/`。独立翻译包的打包命令见[首页](README.md)。
- 汉化修订号使用 `ports/0.9.4/android/UpdateChecker.java` 的 LOCAL_VERSION。自建发行渠道请替换更新地址、镜像服务和下载链接。
- 签名和安装前后的核对项目见[测试交接](ports/0.9.4/v37-测试交接.md)。

## 5. 历史版本维护（仅 0.9.3）

v33 的两个商店入口和编译结果由 scripts/mod_compat.py 与 native/mod_compat.rs 对接，仅适用于上述原版 APK。升级上游时须重新核对调用位置、参数和结构布局。android/ModPolicy.java 决定推荐顺序，android/ModCompat.java 负责窗口及本次编译清单核对。更新离线参考记录时，从 [官方 ARM64 构建记录](https://github.com/starling-client/mod-builds/releases/download/mods-e8f7d1528fd3384287110e52b62f770e0bae0df6/index.json) 保存到 dist/store33.json 后运行下列命令。

```powershell
py -3.13 scripts/store_snapshot.py dist/store33.json
javac --release 8 -encoding UTF-8 -d dist/compatjava android/ModPolicy.java tests/ProbeModPolicy.java
java -cp dist/compatjava io.github.juanluci.starling.ProbeModPolicy
```

编译弹窗的动态提示见 native/build_zh.rs。安装 Python 的 unicorn 模块后，运行 `py -3.13 -m unittest discover -s tests -v`，检查 ARM64 翻译函数、词表和本地 APK。

单独制作背包模组适配包时，把 [上游 0.5.4 源码包](https://github.com/arismoko/sunrise-ports/releases/download/sophisticatedcore/v0.5.4/sophisticatedcore-0.5.4.smod) 放在 dist，然后运行 `py -3.13 scripts/sophisticatedcore_093.py dist/sophisticatedcore-0.5.4.smod dist/sophisticatedcore-0.5.4-Starling-0.9.3.smod`。脚本只接受指定摘要的原包，沿用 GPL-3.0-only 及原始署名。适配包只针对 0.9.3 的 SDK，移除了原版过时的跨版本接口清单。它不嵌入 APK。

常见按钮和提示使用 i18n/launcher.json。添加完整的原文与译文，保留格式占位符。修改动态计数、进度和组合句时，同时检查 native/launcher_zh.rs。更新提示的版本号和服务地址在 android/UpdateChecker.java 中。自建发行渠道请配置自己的更新服务和下载地址。

tests/ProbeJava.java 是供 Android 环境独立验证的解压测试，不会打包进应用。它接收待测 APK 路径和一个尚不存在的临时目录，逐项检查运行包并清理本次测试目录。

tests/ProbeControls.java 需要把测试 DEX 和已安装 APK 同时放入 Android 的类路径。参数依次为 APK 路径和可写的临时目录。它检查资源补齐、滑块贴图缺失及同大小损坏、重复执行和自定义文件保留，不操作实际游戏目录。
