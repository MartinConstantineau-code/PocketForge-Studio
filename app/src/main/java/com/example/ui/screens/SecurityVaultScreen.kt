package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.VaultSecretEntity
import com.example.ui.components.CalmHelperStrip
import com.example.ui.components.CodeTerminalBox
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.viewmodel.ExperienceMode
import com.example.ui.viewmodel.ForgeViewModel
import com.example.ui.viewmodel.SecurityLabState

@Composable
fun SecurityVaultScreen(
    secrets: List<VaultSecretEntity>,
    security: SecurityLabState,
    experienceMode: ExperienceMode,
    viewModel: ForgeViewModel
) {
    if (experienceMode == ExperienceMode.GUIDED) {
        GuidedPrivacyShieldView(
            secrets = secrets,
            security = security,
            viewModel = viewModel
        )
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("AES Vault", "Post-Quantum (Lab)", "Zero-Knowledge (Lab)")

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.background
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label, style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.testTag("security_tab_$idx")
                )
            }
        }

        when (selectedTab) {
            0 -> EncryptedVaultTab(secrets = secrets, security = security, viewModel = viewModel)
            1 -> PostQuantumLabTab(security = security, viewModel = viewModel)
            2 -> ZeroKnowledgeLabTab(security = security, viewModel = viewModel)
        }
    }
}

/**
 * Calm, reassuring Privacy Shield view for beginners and anxiety-sensitive users.
 * Communicates clearly that encryption, post-quantum readiness, and zero-knowledge proofs
 * work automatically without requiring cryptographic expertise.
 */
@Composable
private fun GuidedPrivacyShieldView(
    secrets: List<VaultSecretEntity>,
    security: SecurityLabState,
    viewModel: ForgeViewModel
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingDeleteSecret by remember { mutableStateOf<VaultSecretEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            SectionHeader(
                title = "Your Privacy Shield",
                subtitle = "Everything stays encrypted on your phone automatically",
                icon = Icons.Filled.Spa
            )
        }

        item {
            CalmHelperStrip(
                title = "Your data stays on this device",
                message = "No cloud account or setup is required. Your projects and notes are stored in an encrypted database on this phone, and the app only uses the internet when you choose to download a model or add your own cloud key."
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Text("Automatic Protections Active", style = MaterialTheme.typography.titleMedium)
                ProtectionRow("Encrypted Local Database", "Projects, notes, and secrets are stored in a SQLCipher-encrypted database on this device")
                ProtectionRow("AES-256 Keystore Lock", "Vault secrets are additionally encrypted with your phone's secure keystore")
                ProtectionRow("Offline-First by Default", "Internet is only used when you download a model or enable your own cloud key")
                ProtectionRow("Research Crypto Lab", "Post-quantum and zero-knowledge experiments are learning demos, not certified protection")
                Button(
                    onClick = { viewModel.runGuidedPrivacyCheck() },
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("guided_privacy_check_button")
                ) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Run Offline Privacy Self-Check", style = MaterialTheme.typography.labelLarge)
                }
                if (security.lastGuidedPrivacyCheck.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = security.lastGuidedPrivacyCheck,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Locked Private Notes (${secrets.size})", style = MaterialTheme.typography.titleMedium)
                FilledTonalButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.testTag("guided_add_secret_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Lock Note")
                }
            }
        }

        items(secrets, key = { it.id }) { secret ->
            val revealed = security.decryptedSecretMap[secret.id]
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(secret.label, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (revealed != null) revealed else "Locked safely • Tap eye icon to view",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row {
                        IconButton(onClick = { viewModel.revealOrHideSecret(secret) }) {
                            Icon(
                                imageVector = if (revealed != null) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (revealed != null) "Hide note" else "View note",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = { pendingDeleteSecret = secret }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Delete ${secret.label}",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { viewModel.toggleExperienceMode() },
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open Technical Mode", style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    pendingDeleteSecret?.let { secret ->
        com.example.ui.components.ConfirmDeleteDialog(
            title = "Delete this locked note?",
            message = "'${secret.label}' will be permanently removed from your encrypted vault. This cannot be undone.",
            onConfirm = { viewModel.deleteSecret(secret.id) },
            onDismiss = { pendingDeleteSecret = null }
        )
    }

    if (showAddDialog) {
        AddSecretDialog(
            onDismiss = { showAddDialog = false },
            onSave = { label, cat, value, pqc ->
                viewModel.storeSecret(label, cat, value, pqc)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun ProtectionRow(title: String, detail: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EncryptedVaultTab(
    secrets: List<VaultSecretEntity>,
    security: SecurityLabState,
    viewModel: ForgeViewModel
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingDeleteSecret by remember { mutableStateOf<VaultSecretEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Encrypted Local Vault",
                subtitle = "AndroidKeyStore AES-256-GCM • Zero cloud sync",
                icon = Icons.Filled.Lock,
                trailing = {
                    FilledTonalButton(
                        onClick = { showAddDialog = true },
                        modifier = Modifier.testTag("add_vault_secret_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Store")
                    }
                }
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(
                        text = if (security.hardwareKeystoreReady) "AndroidKeyStore Active" else "Local Key Active",
                        color = MaterialTheme.colorScheme.primary,
                        icon = Icons.Filled.EnhancedEncryption
                    )
                    StatusPill(
                        text = "AES-256-GCM",
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Text(
                    text = "All workspace secrets, RAG documents, and LoRA adapter artifacts are authenticated and encrypted locally before touching flash storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(secrets, key = { it.id }) { secret ->
            val revealed = security.decryptedSecretMap[secret.id]
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(secret.label, style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(text = secret.category, color = MaterialTheme.colorScheme.secondary)
                            if (secret.pqcProtected) {
                                StatusPill(text = "PQC Hybrid", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Row {
                        IconButton(onClick = { viewModel.revealOrHideSecret(secret) }) {
                            Icon(
                                imageVector = if (revealed != null) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (revealed != null) "Hide secret" else "Decrypt secret",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = { pendingDeleteSecret = secret }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Delete secret ${secret.label}",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                CodeTerminalBox(
                    title = if (revealed != null) "Decrypted Plaintext" else "AES-256-GCM Ciphertext",
                    code = revealed ?: "${secret.cipherTextBase64.take(56)}... (IV: ${secret.ivBase64})"
                )
            }
        }
    }

    pendingDeleteSecret?.let { secret ->
        com.example.ui.components.ConfirmDeleteDialog(
            title = "Delete this locked note?",
            message = "'${secret.label}' will be permanently removed from your encrypted vault. This cannot be undone.",
            onConfirm = { viewModel.deleteSecret(secret.id) },
            onDismiss = { pendingDeleteSecret = null }
        )
    }

    if (showAddDialog) {
        AddSecretDialog(
            onDismiss = { showAddDialog = false },
            onSave = { label, cat, value, pqc ->
                viewModel.storeSecret(label, cat, value, pqc)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun PostQuantumLabTab(
    security: SecurityLabState,
    viewModel: ForgeViewModel
) {
    var payloadInput by remember {
        mutableStateOf("Flutter App Bundle SHA-256 + Offline PostgreSQL Seed")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Post-Quantum Cryptography",
                subtitle = "Ring-LWE Lattice KEM (q=3329) + AES-256-GCM + Lamport Signatures",
                icon = Icons.Filled.Security
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Active Lattice Keypair", style = MaterialTheme.typography.titleMedium)
                    FilledTonalButton(
                        onClick = { viewModel.generateNewLatticeKeys() },
                        modifier = Modifier.testTag("rotate_pqc_keys_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Rotate")
                    }
                }
                val kp = security.activeKeyPair
                if (kp != null) {
                    StatusPill(text = kp.keyId, color = MaterialTheme.colorScheme.secondary, icon = Icons.Filled.Key)
                    CodeTerminalBox(
                        title = "Ring Z_${kp.modulusQ}[x]/(x^${kp.degreeN} + 1)",
                        code = buildString {
                            appendLine("Public Fingerprint: ${kp.fingerprint}")
                            appendLine("a(x)[0..7]: ${kp.publicA.take(8).joinToString(", ")}")
                            appendLine("t(x)[0..7]: ${kp.publicT.take(8).joinToString(", ")}")
                        }.trimEnd()
                    )
                }
            }
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Text("Hybrid PQC Envelope Seal & Hash-Based Signing", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = payloadInput,
                    onValueChange = { payloadInput = it },
                    label = { Text("Payload to protect against quantum harvest attacks") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pqc_payload_input")
                )
                Button(
                    onClick = { viewModel.runPqcHybridSealAndVerify(payloadInput) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_pqc_seal_button")
                ) {
                    Icon(Icons.Filled.EnhancedEncryption, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Encapsulate, Seal & Verify Locally")
                }
            }
        }

        security.lastEnvelope?.let { env ->
            item {
                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                    StatusPill(
                        text = "Decapsulation & AES-GCM Round-Trip Verified",
                        color = MaterialTheme.colorScheme.primary,
                        icon = Icons.Filled.VerifiedUser
                    )
                    CodeTerminalBox(
                        title = env.algorithm,
                        code = buildString {
                            appendLine("KEM Shared Secret Prefix: ${env.kemDigest}...")
                            appendLine("Ciphertext u[0..5]: ${env.ciphertextU.take(6).joinToString(", ")}")
                            appendLine("Ciphertext v[0..5]: ${env.ciphertextV.take(6).joinToString(", ")}")
                            appendLine("AES-GCM Cipher: ${env.cipherTextBase64.take(40)}...")
                            appendLine("Decapsulated Plaintext: ${security.lastDecryptedEnvelopeText}")
                        }.trimEnd()
                    )
                    security.lastSignature?.let { sig ->
                        CodeTerminalBox(
                            title = "${sig.algorithm} • Verified=${sig.verified}",
                            code = buildString {
                                appendLine("Message SHA-256: ${sig.messageHashHex.take(36)}...")
                                appendLine("PubKey Merkle Root: ${sig.publicKeyFingerprint}")
                                appendLine("Revealed Chain Hash: ${sig.revealedChainHex}")
                            }.trimEnd()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZeroKnowledgeLabTab(
    security: SecurityLabState,
    viewModel: ForgeViewModel
) {
    var statementLabel by remember { mutableStateOf("Private Device Ownership Claim") }
    var secretWitness by remember { mutableStateOf("my-offline-biometric-seed-2026") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Zero-Knowledge Proofs (NIZKP)",
                subtitle = "Schnorr Fiat-Shamir over 1536-bit safe prime cyclic group",
                icon = Icons.Filled.VerifiedUser
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Text(
                    text = "Prove you know a secret witness x such that Y = g^x mod p without ever transmitting or revealing x.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = statementLabel,
                    onValueChange = { statementLabel = it },
                    label = { Text("Public Statement Context") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secretWitness,
                    onValueChange = { secretWitness = it },
                    label = { Text("Private Witness (Never leaves device)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("zkp_witness_input")
                )
                Button(
                    onClick = { viewModel.generateZkProof(statementLabel, secretWitness) },
                    enabled = secretWitness.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("generate_zkp_button")
                ) {
                    Text("Generate Non-Interactive ZK Proof")
                }
            }
        }

        security.activeZkProof?.let { proof ->
            item {
                StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                    Text("Public Proof Transcript (Zero Secret Leaked)", style = MaterialTheme.typography.titleMedium)
                    CodeTerminalBox(
                        title = "Schnorr Fiat-Shamir Proof",
                        code = buildString {
                            appendLine("Statement: ${proof.statementLabel}")
                            appendLine("Public Key Y = g^x mod p: ${proof.publicKeyYHex.take(36)}...")
                            appendLine("Commitment R = g^k mod p: ${proof.commitmentRHex.take(36)}...")
                            appendLine("Challenge c = H(stmt||g||Y||R): ${proof.challengeCHex.take(36)}...")
                            appendLine("Response s = (k + c·x) mod q: ${proof.responseSHex.take(36)}...")
                        }.trimEnd()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.verifyActiveZkProof(tamper = false) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("verify_zkp_valid_button")
                        ) {
                            Text("Verify Proof")
                        }
                        OutlinedButton(
                            onClick = { viewModel.verifyActiveZkProof(tamper = true) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("verify_zkp_tamper_button")
                        ) {
                            Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Tamper Test")
                        }
                    }
                }
            }
        }

        security.lastZkVerification?.let { res ->
            item {
                val color = if (res.isValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                StudioCard(accentColor = color) {
                    StatusPill(
                        text = if (res.isValid) "PROOF VERIFIED" else "PROOF REJECTED (SOUNDNESS)",
                        color = color,
                        icon = if (res.isValid) Icons.Filled.VerifiedUser else Icons.Filled.Warning
                    )
                    Text(res.summary, style = MaterialTheme.typography.bodyMedium)
                    CodeTerminalBox(
                        title = "Equation Check: g^s mod p == (R · Y^c) mod p",
                        code = "LHS: ${res.leftHandSidePrefix}...\nRHS: ${res.rightHandSidePrefix}..."
                    )
                }
            }
        }
    }
}

@Composable
private fun AddSecretDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, Boolean) -> Unit
) {
    var label by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Private Note") }
    var value by remember { mutableStateOf("") }
    var pqc by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Lock a Private Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Name") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("Category") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Private Content") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Post-Quantum Protection", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = pqc, onCheckedChange = { pqc = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(label, category, value, pqc) },
                enabled = label.isNotBlank() && value.isNotBlank(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Encrypt & Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
