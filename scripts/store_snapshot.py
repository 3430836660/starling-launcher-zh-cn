"""Generate offline hints. Only Starling's own registry can supply downloads."""
from pathlib import Path
import json
import re
import sys

BUILD = "e8f7d1528fd3384287110e52b62f770e0bae0df6"
ABI = "arm64-v8a"
URL = f"https://github.com/starling-client/mod-builds/releases/download/mods-{BUILD}/index.json"


def snapshot(data):
    if data.get("schema") != 1 or data.get("build") != BUILD:
        raise ValueError("Wrong store build")
    rows = {}
    for kind, state in [("failed", "-"), ("mods", "+")]:
        for row in data[kind]:
            sha = row.get("source", "")
            if (row.get("abi") != ABI or row.get("build") != BUILD or row.get("mods")
                    or not re.fullmatch("[a-f0-9]{64}", sha)
                    or row.get("job") != sha[:32] + "." + ABI):
                continue
            if state == "+":
                if (row.get("state") != "done" or row.get("file") != row["job"] + ".so"
                        or not re.fullmatch("[a-f0-9]{64}", row.get("sha256", ""))
                        or not row.get("identity", "").startswith(BUILD + " " + row["id"] + " ")
                        or row.get("size", 0) <= 0):
                    continue
            elif not row.get("settled") or row.get("state") != "failed":
                continue
            rows[sha] = state
    if not rows or "+" not in rows.values():
        raise ValueError("No build records")
    return BUILD + "\n" + "".join(rows[k] + k + "\n" for k in sorted(rows))


if __name__ == "__main__":
    table = snapshot(json.loads(Path(sys.argv[1]).read_bytes()))
    Path(__file__).resolve().parents[1].joinpath("android/store-093.txt").write_bytes(table.encode())
    print(table.count("+"), "built,", table.count("-"), "previous failures")
