"""把官方固定版本的 OpenJDK 25 转成可流式读取的 ZIP。"""

import hashlib
import posixpath
import tarfile
import zipfile
from pathlib import Path

JRE = Path(__file__).resolve().parents[1] / "inputs"
HASH = "d3eb7afe2240c26728a1bb440502c5f18ac3883e932d202dd7f0c9bcbbce4c37"


def build_zip():
    source = JRE / "jre25-android-arm64.tar.xz"
    if hashlib.sha256(source.read_bytes()).hexdigest() != HASH:
        raise ValueError("OpenJDK archive does not match the 0.9.4 ARM64 release")

    # 顺序读取一次。将许可证的符号链接展开为副本，避免反复解压 XZ。
    output = JRE / "runtime.zip"
    licenses, links = {}, {}
    with (
        tarfile.open(source, "r|xz") as archive,
        zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as dest,
    ):
        for item in archive:
            if item.isdir():
                continue
            name = posixpath.normpath(item.name)
            if name.startswith("/") or ".." in name.split("/"):
                raise ValueError(name)
            if item.issym() and name.startswith("legal/"):
                links[name] = posixpath.normpath(
                    posixpath.join(posixpath.dirname(name), item.linkname)
                )
                continue
            if not item.isfile():
                raise ValueError(name)
            content = archive.extractfile(item).read()
            if name.startswith("legal/"):
                licenses[name] = content
            dest.writestr(name, content)
        for name, target in links.items():
            dest.writestr(name, licenses[target])

    with zipfile.ZipFile(output) as check:
        if (
            len(check.namelist()) != 291
            or check.testzip() is not None
            or "lib/server/libjvm.so" not in check.namelist()
        ):
            raise ValueError("Incomplete runtime archive")
    return output
