"""Keep v35 unchanged except for the rebuilt host and optional source notices."""
import hashlib
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from build import TOOLS, HOST

V35 = "41f01e808a1ead3b9bab68b69872dd532dc4e9cf8e3d8e1c2fccd974eee45929"


def package(base, built, out):
    if hashlib.sha256(base.read_bytes()).hexdigest() != V35 or out.exists():
        raise ValueError("Expected original signed catalog-v3 base and unused output path")
    out.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=out.parent) as tmp:
        raw = Path(tmp) / "unsigned.apk"
        with ZipFile(base) as old, ZipFile(built) as new, ZipFile(raw, "w") as apk:
            if old.read("AndroidManifest.xml") != new.read("AndroidManifest.xml"):
                raise ValueError("Manifest mismatch")
            for entry in old.infolist():
                if not entry.filename.startswith("META-INF/"):
                    src = new if entry.filename == HOST else old
                    apk.writestr(entry, src.read(entry.filename))
            for path in sorted((Path(__file__).resolve().parents[1] / "licenses/mods").glob("*.txt")):
                apk.write(path, "assets/licenses/mods/" + path.name)
        align = str(TOOLS / "zipalign.exe")
        subprocess.run([align, "-P", "16", "4", raw, out], check=True)
        subprocess.run([align, "-c", "-P", "16", "4", out], check=True)


if __name__ == "__main__":
    package(*map(Path, sys.argv[1:]))
