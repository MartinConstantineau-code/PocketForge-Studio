package com.example

import com.example.crypto.KeystoreCryptoEngine
import com.example.crypto.PostQuantumEngine
import com.example.crypto.ZeroKnowledgeEngine
import com.example.data.local.FineTuneSampleEntity
import com.example.data.local.LocalModelEntity
import com.example.data.local.PostgresCompatEngine
import com.example.data.local.PostgresTranspileOutcome
import com.example.data.local.VectorChunkEntity
import com.example.engine.OfflineAiOrchestrator
import com.example.engine.UiBlockType
import com.example.engine.VectorRagEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgeEnginesUnitTest {

    @Test
    fun pqcRingLweKemRoundTripMatchesSharedSecret() {
        val pqc = PostQuantumEngine()
        val keyPair = pqc.generateLatticeKeyPair()
        val encap = pqc.encapsulate(keyPair)
        val decapSecret = pqc.decapsulate(keyPair, encap.ciphertextU, encap.ciphertextV)
        assertArrayEquals(encap.sharedSecretBytes, decapSecret)
    }

    @Test
    fun pqcLamportHashSignatureVerifies() {
        val pqc = PostQuantumEngine()
        val sig = pqc.signArtifactHashBased("ForgeLocal Offline Flutter Bundle v1")
        assertTrue(sig.verified)
        assertEquals(32, sig.publicKeyFingerprint.length)
    }

    @Test
    fun schnorrZkpCompletenessAndTamperSoundness() {
        val zkp = ZeroKnowledgeEngine()
        val proof = zkp.generateProof("Device Ownership Claim", "sovereign-secret-witness-99")
        val validResult = zkp.verifyProof(proof)
        assertTrue(validResult.isValid)

        val tampered = zkp.tamperProof(proof)
        val invalidResult = zkp.verifyProof(tampered)
        assertFalse(invalidResult.isValid)
    }

    @Test
    fun vectorRagRanksRelevantChunkFirst() {
        val rag = VectorRagEngine()
        val doc1 = "Post-quantum Ring-LWE lattice key encapsulation protects offline mobile apps."
        val doc2 = "Recipe for sourdough bread with flour water and salt."
        val chunks = listOf(
            VectorChunkEntity(1, 1, "PQC Spec", "sec", 0, doc1, rag.serializeVector(rag.embed(doc1))),
            VectorChunkEntity(2, 2, "Bread", "food", 0, doc2, rag.serializeVector(rag.embed(doc2)))
        )
        val hits = rag.searchTopK("post quantum lattice mobile encryption", chunks, topK = 2)
        assertEquals("PQC Spec", hits.first().documentTitle)
        assertTrue(hits.first().score > hits.last().score)
    }

    @Test
    fun postgresCompatTranspilesDdlReturningAndMetaCommands() {
        val pg = PostgresCompatEngine()

        val ddl = pg.transpile(
            "CREATE TABLE entries (id SERIAL PRIMARY KEY, payload JSONB DEFAULT '{}'::jsonb, created_at TIMESTAMPTZ DEFAULT NOW());"
        ) as PostgresTranspileOutcome.ExecutableSql
        assertTrue(ddl.executableSql.contains("INTEGER PRIMARY KEY AUTOINCREMENT"))
        assertTrue(ddl.executableSql.contains("DEFAULT (datetime('now'))"))
        assertFalse(ddl.executableSql.contains("::jsonb"))

        val insertReturning = pg.transpile(
            "INSERT INTO pg_notes (title, metadata) VALUES ('Hello', '{}'::jsonb) RETURNING *;"
        ) as PostgresTranspileOutcome.ExecutableSql
        assertEquals("pg_notes", insertReturning.returningTable)
        assertFalse(insertReturning.executableSql.contains("RETURNING"))

        val ext = pg.transpile("CREATE EXTENSION IF NOT EXISTS vector;")
        assertTrue(ext is PostgresTranspileOutcome.ExtensionStatement)
        assertEquals("vector", (ext as PostgresTranspileOutcome.ExtensionStatement).extensionName)

        val meta = pg.transpile("\\dt")
        assertTrue(meta is PostgresTranspileOutcome.MetaCommand)
        assertEquals("\\dt", (meta as PostgresTranspileOutcome.MetaCommand).command)
    }

    @Test
    fun offlineAiOrchestratorExtractsDomainComposesBlocksAndAppliesLora() {
        val rag = VectorRagEngine()
        val orchestrator = OfflineAiOrchestrator(rag, KeystoreCryptoEngine(ephemeralForTests = true))

        val models = listOf(
            LocalModelEntity(
                id = "m_uninstalled_active",
                name = "Phantom Uninstalled",
                family = "Test",
                role = "CODER",
                format = "GGUF",
                quantization = "Q4",
                parameterSize = "3B",
                fileSizeMb = 1000,
                localPath = "",
                sha256 = "",
                isInstalled = false,
                isActiveForRole = true,
                engineType = "LLAMA_CPP_READY"
            ),
            LocalModelEntity(
                id = "m_coder_live",
                name = "Qwen 2.5 Coder 3B",
                family = "Qwen",
                role = "CODER",
                format = "GGUF",
                quantization = "Q4_K_M",
                parameterSize = "3B",
                fileSizeMb = 1900,
                localPath = "local_models/qwen.gguf",
                sha256 = "abc123",
                isInstalled = true,
                isActiveForRole = true,
                engineType = "LLAMA_CPP_READY"
            )
        )

        val summaryReport = orchestrator.executePipeline(
            userGoal = "Add a calm daily summary strip",
            steps = orchestrator.defaultPipelineSteps(),
            installedModels = models,
            ragHits = emptyList(),
            fineTuneSamples = emptyList()
        )
        assertEquals(UiBlockType.METRIC_ROW, summaryReport.suggestedBlock?.type)
        assertFalse(summaryReport.modelsInvoked.any { it.contains("Phantom") })
        assertTrue(summaryReport.modelsInvoked.any { it.contains("Qwen 2.5 Coder") })

        val groceryReport = orchestrator.executePipeline(
            userGoal = "Add a grocery tracker with search",
            steps = orchestrator.defaultPipelineSteps(),
            installedModels = models,
            ragHits = emptyList(),
            fineTuneSamples = listOf(
                FineTuneSampleEntity(
                    adapterName = "grocery_lora",
                    instruction = "Add a grocery tracker with offline search",
                    expectedOutput = "Provision groceries table with local vector search."
                )
            )
        )
        assertTrue(groceryReport.generatedSqlDdl.contains("CREATE TABLE IF NOT EXISTS groceries"))
        assertTrue(groceryReport.generatedDartPreview.contains("class "))
        assertTrue(groceryReport.suggestedBlocks.any { it.type == UiBlockType.SQL_FORM && it.boundTable == "groceries" })
        assertTrue(groceryReport.suggestedBlocks.any { it.type == UiBlockType.LOCAL_AI_PANEL })
    }

    @Test
    fun quotedPostgresTokensStayLiteral() {
        val sql = """SELECT 'UUID', 'BOOLEAN', 'a''b::text', "JSONB" /* ILIKE */"""
        val output = PostgresCompatEngine().transpile(sql) as PostgresTranspileOutcome.ExecutableSql
        assertEquals(sql, output.executableSql)
    }

    @Test
    fun rejectPartialModelOutputAndPreserveUnicode() {
        val partial = "<html><body>" + "abc".repeat(100)
        assertTrue(com.example.engine.extractStandaloneHtml(partial) == null)
        val rag = VectorRagEngine()
        assertTrue(rag.embed("東京").any { it != 0f })
        assertTrue(rag.embed("Équipe").contentEquals(rag.embed("E\u0301quipe")))
    }
}
