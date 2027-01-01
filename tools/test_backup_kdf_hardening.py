#!/usr/bin/env python3
"""Static regression guard for temporary key-material cleanup structure."""
from pathlib import Path

source = (Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/data/local/PortableBackupManager.kt").read_text()
checks = [
    "var keyParameter: org.bouncycastle.crypto.params.KeyParameter? = null",
    "generator.init(passwordBytes, salt, 120_000)",
    "keyParameter = generator.generateDerivedParameters(256)",
    "} finally {",
    "java.util.Arrays.fill(passwordBytes, 0)",
    "keyParameter?.key?.let { java.util.Arrays.fill(it, 0) }",
]
missing = [x for x in checks if x not in source]
if missing:
    raise SystemExit("KDF cleanup regression: missing " + ", ".join(missing))
derive = source[source.index("private fun deriveKey"):source.index("fun encrypt(passphrase")]
if derive.index("try {") > derive.index("generator.init"):
    raise SystemExit("KDF cleanup regression: derivation initialization is outside the cleanup-protected try block")
print("backup KDF cleanup regression checks passed")
