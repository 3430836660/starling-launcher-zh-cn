"""从官方 ARM64 APK 和本仓库的汉化源码构建。默认输出未签名 APK。"""

import hashlib
import os
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

import controls
import recovery
from resources import HOST, ROOT, android_strings, libraries, lowbudget
from runtime import build_zip

INPUTS = ROOT / "inputs"
OFFICIAL = INPUTS / "starling-0.9.4-arm64-v8a.apk"
EXPECTED = "2bc0841f5cc6bba68a628d1676c8acf5dfcb728673b9b6c662c183cf49d45993"
PACKAGE = "io/github/juanluci/starling"
SDK = Path(os.environ["ANDROID_HOME"])
TOOLS = SDK / "build-tools/35.0.0"
PLATFORM = SDK / "platforms/android-35/android.jar"
SMALI = os.pathsep.join(map(str, sorted(Path(os.environ["SMALI_HOME"]).glob("*.jar"))))


def run(*args):
    subprocess.run(args, check=True)


def opt_out_of_official_updates(code):
    """The independently signed Chinese APK cannot install official releases over itself."""
    # 0.9.4 poll_update_offer uses the second app_version() field to opt in.
    # Keep versionName(), Android flags and the two Chinese update checks intact.
    declaration = ".method public releaseBuild()Z\n"
    if code.count(declaration) != 1:
        raise ValueError("Expected StarlingActivity.releaseBuild()Z")
    before, body = code.split(declaration)
    method, end, after = body.partition(".end method")
    if not end or ".method " in method or "and-int/lit8 v0, v0, 0x2" not in method:
        raise ValueError("Unexpected official update eligibility check")
    return before + declaration + "    .registers 2\n    const/4 v0, 0x0\n    return v0\n" + end + after


def assemble(apk, tmp):
    """从原版 DEX 生成中间文件，并编译本地 Java 组件。"""
    source = tmp / "source"
    java = tmp / "java"
    java.mkdir()
    (tmp / "official.dex").write_bytes(apk.read("classes.dex"))
    run(
        "java",
        "-cp",
        SMALI,
        "org.jf.baksmali.Main",
        "disassemble",
        tmp / "official.dex",
        "-o",
        source,
    )
    run(
        "javac",
        "-encoding",
        "UTF-8",
        "--release",
        "8",
        "-classpath",
        PLATFORM,
        "-d",
        java,
        *sorted((ROOT / "android").glob("*.java")),
    )
    run(
        "java",
        "-cp",
        TOOLS / "lib/d8.jar",
        "com.android.tools.r8.D8",
        "--min-api",
        "26",
        "--lib",
        PLATFORM,
        "--output",
        java,
        *sorted(java.rglob("*.class")),
    )
    run(
        "java",
        "-cp",
        SMALI,
        "org.jf.baksmali.Main",
        "disassemble",
        java / "classes.dex",
        "-o",
        tmp / "components",
    )
    for component in (tmp / "components" / PACKAGE).glob("*.smali"):
        dest = source / PACKAGE / component.name
        if dest.exists():
            raise ValueError(f"Duplicate class {component.name}")
        dest.write_bytes(component.read_bytes())
    activity = source / PACKAGE / "StarlingActivity.smali"
    code = activity.read_text(encoding="utf8")
    code = opt_out_of_official_updates(code)
    marker = ".method protected onCreate(Landroid/os/Bundle;)V\n    .registers 5\n"
    if code.count(marker) != 1:
        raise ValueError("Unexpected StarlingActivity source")
    calls = [
        "LangFixer;->check(Landroid/content/Context;)V",
        "LocalJava;->prepare(Landroid/content/Context;)V",
        "ControlTextures;->restore(Landroid/content/Context;)V",
        "UpdateChecker;->check(Landroid/app/Activity;)V",
        "ModCompat;->bind(Landroid/app/Activity;)V",
    ]
    startup = "".join(
        f"\n    invoke-static {{p0}}, L{PACKAGE}/{method}\n" for method in calls
    )
    hold = (
        f"    invoke-static {{p0, p1, p2, p3}}, L{PACKAGE}/WorkService;"
        "->hold(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;Z)V"
    )
    observe = (
        f"    invoke-static {{p0, p1, p3}}, L{PACKAGE}/ControlPreparation;"
        "->observe(Landroid/content/Context;Ljava/lang/String;Z)V"
    )
    if code.count(hold) != 1:
        raise ValueError("Unexpected preparation lifecycle")
    code = code.replace(hold, hold + "\n\n" + observe)
    callback = "    invoke-super {p0, p1, p2, p3}, Landroid/app/NativeActivity;->onActivityResult(IILandroid/content/Intent;)V"
    if code.count(callback) != 1:
        raise ValueError("Expected Starling document result handler")
    code = code.replace(callback, callback + f"""
    invoke-static {{p0, p1, p2, p3}}, L{PACKAGE}/CatalogPack;->result(Landroid/app/Activity;IILandroid/content/Intent;)Z
    move-result v0
    if-eqz v0, :starling_original_result
    return-void
    :starling_original_result
""")
    activity.write_text(code.replace(marker, marker + startup), encoding="utf8")
    recovery.attach(source / PACKAGE, PACKAGE)
    run(
        "java",
        "-cp",
        SMALI,
        "org.jf.smali.Main",
        "assemble",
        source,
        "-o",
        tmp / "app.dex",
    )
    return (tmp / "app.dex").read_bytes()


def package(tmp):
    with zipfile.ZipFile(OFFICIAL) as src:
        replacements = libraries(src, INPUTS / "NotoSansSC-source.ttf")
        replacements[controls.KIT] = controls.prepare_kit(
            src.read(controls.KIT), src.read(HOST), INPUTS / "controls"
        )
        replacements["classes.dex"] = assemble(src, tmp)
        replacements["resources.arsc"] = android_strings(src.read("resources.arsc"))
        replacements["assets/lowbudget.zip"] = lowbudget(
            src.read("assets/lowbudget.zip")
        )
        with zipfile.ZipFile(tmp / "unsigned.apk", "w") as out:
            for item in src.infolist():
                name = item.filename
                if name.startswith("META-INF/"):
                    continue
                content = (
                    replacements.pop(name) if name in replacements else src.read(item)
                )
                out.writestr(item, content)
            if replacements:
                raise ValueError(f"Missing components: {list(replacements)}")
            out.write(
                build_zip(), "assets/jre25-arm64.zip", compress_type=zipfile.ZIP_STORED
            )
            out.write(ROOT / "android/store-093.txt", "assets/mod-builds.txt",
                      compress_type=zipfile.ZIP_DEFLATED)
            for path in sorted((ROOT / "licenses").rglob("*")):
                if path.is_file():
                    group = path.parent.name if path.parent.name in ("jre25", "mods") else "zh"
                    out.write(path, f"assets/licenses/{group}/{path.name}")


def build():
    if not __debug__:
        raise RuntimeError(
            "Run Python without -O to keep native layout assertions enabled"
        )
    if hashlib.sha256(OFFICIAL.read_bytes()).hexdigest() != EXPECTED:
        raise ValueError("Expected the official Starling v0.9.4 ARM64 APK")
    source = (ROOT / "android/UpdateChecker.java").read_text(encoding="utf8")
    version = re.search(r"LOCAL_VERSION\s*=\s*(\d+);", source).group(1)
    dest = Path(os.environ.get("STARLING_OUTPUT", ROOT / "dist"))
    dest.mkdir(exist_ok=True)
    key = os.getenv("STARLING_KEYSTORE")
    name = f"Starling-0.9.4-zh-v{version}" + ("" if key else "-unsigned") + ".apk"
    final = dest / name
    if final.exists():
        raise FileExistsError(final)
    with tempfile.TemporaryDirectory(dir=dest) as folder:
        tmp = Path(folder)
        package(tmp)
        aligned = tmp / "aligned.apk"
        run(TOOLS / "zipalign.exe", "-P", "16", "4", tmp / "unsigned.apk", aligned)
        run(TOOLS / "zipalign.exe", "-c", "-P", "16", "4", aligned)
        if key:
            signer = TOOLS / "lib/apksigner.jar"
            signed = tmp / "signed.apk"
            run("java", "-jar", signer, "sign", "--ks", key, "--out", signed, aligned)
            run("java", "-jar", signer, "verify", signed)
            signed.rename(final)
        else:
            aligned.rename(final)
    print(final)


if __name__ == "__main__":
    build()
