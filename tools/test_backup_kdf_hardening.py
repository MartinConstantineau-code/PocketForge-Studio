#!/usr/bin/env python3
"""Static regression guard for allocation-stable standard PBKDF2 and key cleanup."""
from pathlib import Path

source = (Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/data/local/PortableBackupManager.kt").read_text()
checks = [
    "private fun utf8PasswordBytes(passphrase: CharArray): ByteArray",
    "private fun pbkdf2HmacSha256Block(passwordBytes: ByteArray, salt: ByteArray, iterations: Int): ByteArray",
    'javax.crypto.Mac.getInstance("HmacSHA256")',
    "repeat(iterations - 1)",
    "java.util.Arrays.fill(firstInput, 0)",
    "java.util.Arrays.fill(passwordBytes, 0)",
    "derived?.let { java.util.Arrays.fill(it, 0) }",
    "return SecretKeySpec(derived, \"AES\")",
]
missing = [x for x in checks if x not in source]
if missing:
    raise SystemExit("KDF hardening regression: missing " + ", ".join(missing))
if "org.bouncycastle" in source:
    raise SystemExit("KDF hardening regression: broad Bouncy Castle production dependency reintroduced")
derive = source[source.index("private fun deriveKey"):source.index("fun encrypt(passphrase")]
if derive.index("try {") > derive.index("pbkdf2HmacSha256Block"):
    raise SystemExit("KDF cleanup regression: derivation is outside the cleanup-protected try block")
print("backup KDF hardening regression checks passed")
