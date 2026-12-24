"""Dependency-free native Android build for KiteNextApp (SDK 34, JDK 21)."""
import hashlib
import json
import os
import secrets
import shutil
import subprocess
import zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent
KITE_NEXT = Path("/home/xuanmojinxue/KiteNext")
SDK = Path(os.environ.get("ANDROID_HOME", str(Path.home() / "Android/Sdk")))
JAVA = Path("/etc/profiles/per-user/xuanmojinxue/bin")
TOOLS = SDK / "build-tools/34.0.0"
JAR = SDK / "platforms/android-34/android.jar"
BUILD = ROOT / ".build"
PRIVATE = ROOT / "private"
ASSETS = ROOT / "assets"
DIST = ROOT / "dist"

for d in (BUILD, ASSETS, DIST):
    d.mkdir(parents=True, exist_ok=True)


def run(*cmd):
    subprocess.run([str(x) for x in cmd], check=True)


# Copy latest KiteNext binaries into assets/
shutil.copy2(
    KITE_NEXT / "target/aarch64-unknown-linux-musl/release/kite-next",
    ASSETS / "kite-next",
)
shutil.copy2(
    KITE_NEXT / "crates/kite-ebpf/target/bpfel-unknown-none/release/kite-ebpf",
    ASSETS / "kite-ebpf",
)

signing = PRIVATE / "signing.json"
key = PRIVATE / "signing.p12"
password_file = PRIVATE / "signing.password"
if not signing.exists():
    PRIVATE.mkdir(exist_ok=True)
    password = secrets.token_urlsafe(24)
    signing.write_text(json.dumps({"password": password}), encoding="utf8")
password = json.loads(signing.read_text(encoding="utf8"))["password"]
password_file.write_text(password, encoding="utf8")
if not key.exists():
    run(
        JAVA / "keytool", "-genkeypair", "-keystore", key, "-storetype", "PKCS12",
        "-storepass:file", password_file, "-keypass:file", password_file,
        "-alias", "kitenext", "-keyalg", "RSA", "-keysize", "3072",
        "-validity", "10000", "-dname", "CN=KiteNext, O=KiteNext, C=CN",
    )

resources = BUILD / "resources.zip"
generated = BUILD / "generated"
classes = BUILD / "classes"
dex = BUILD / "dex"
for p in (generated, classes, dex):
    p.mkdir(exist_ok=True)
for folder, pattern in ((classes, "*.class"), (dex, "*.dex")):
    for p in folder.rglob(pattern):
        p.unlink()

run(TOOLS / "aapt2", "compile", "--dir", ROOT / "res", "-o", resources)
unsigned = BUILD / "unsigned.apk"
run(
    TOOLS / "aapt2", "link", "-I", JAR, "--manifest", ROOT / "AndroidManifest.xml",
    "-A", ASSETS, "--java", generated, "-o", unsigned, resources,
)

sources = list((ROOT / "src").rglob("*.java")) + list(generated.rglob("*.java"))
argfile = BUILD / "sources.txt"
argfile.write_text("\n".join('"' + str(p) + '"' for p in sources), encoding="utf8")
run(
    JAVA / "javac", "-encoding", "UTF-8", "--release", "11",
    "-classpath", str(JAR), "-d", classes, "@" + str(argfile),
)

class_jar = BUILD / "classes.jar"
with zipfile.ZipFile(class_jar, "w") as z:
    for p in classes.rglob("*.class"):
        z.write(p, p.relative_to(classes).as_posix())

run(
    JAVA / "java", "-cp", TOOLS / "lib/d8.jar", "com.android.tools.r8.D8",
    "--min-api", "26", "--lib", JAR, "--output", dex, class_jar,
)

with zipfile.ZipFile(unsigned, "a") as z:
    for p in dex.glob("classes*.dex"):
        z.write(p, p.name)

aligned = BUILD / "aligned.apk"
run(TOOLS / "zipalign", "-p", "-f", "4", unsigned, aligned)

version = ET.parse(ROOT / "AndroidManifest.xml").getroot().get(
    "{http://schemas.android.com/apk/res/android}versionName"
)
apk = DIST / f"KiteNext-v{version}.apk"
run(
    JAVA / "java", "-jar", TOOLS / "lib/apksigner.jar", "sign",
    "--ks", key, "--ks-key-alias", "kitenext",
    "--ks-pass", "file:" + str(password_file), "--out", apk, aligned,
)
print(json.dumps({
    "apk": str(apk),
    "bytes": apk.stat().st_size,
    "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
}))
