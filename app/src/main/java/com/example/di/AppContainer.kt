package com.example.di

import android.content.Context
import com.example.crypto.KeystoreCryptoEngine
import com.example.crypto.PostQuantumEngine
import com.example.crypto.ZeroKnowledgeEngine
import com.example.data.local.ForgeDatabase
import com.example.data.local.LocalWorkspaceFileManager
import com.example.data.local.UserSqlEngine
import com.example.data.repository.ForgeRepository
import com.example.engine.ByokCloudAiEngine
import com.example.engine.FlutterCodeGenerator
import com.example.engine.LiteRtLlmRuntime
import com.example.engine.OfflineAiOrchestrator
import com.example.engine.VectorRagEngine

/**
 * Manual dependency injection container keeping all engines modular,
 * testable, and local-first (on-device LiteRT-LM neural runtime + optional BYOK).
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val cryptoEngine = KeystoreCryptoEngine()
    private val pqcEngine = PostQuantumEngine(cryptoEngine)
    private val zkpEngine = ZeroKnowledgeEngine()
    private val database = ForgeDatabase.getInstance(appContext)
    private val sqlEngine = UserSqlEngine(appContext)
    private val fileManager = LocalWorkspaceFileManager(appContext)
    private val ragEngine = VectorRagEngine()
    private val flutterGenerator = FlutterCodeGenerator(persistenceJs = com.example.engine.ForgePersistenceJs.fromAssets(appContext))
    private val aiOrchestrator = OfflineAiOrchestrator(ragEngine, cryptoEngine)
    private val liteRtRuntime = LiteRtLlmRuntime(appContext)
    private val byokEngine = ByokCloudAiEngine()

    val repository = ForgeRepository(
        appContext = appContext,
        db = database,
        draftStore = com.example.data.local.EditorDraftStore(appContext),
        sqlEngine = sqlEngine,
        fileManager = fileManager,
        ragEngine = ragEngine,
        flutterGenerator = flutterGenerator,
        aiOrchestrator = aiOrchestrator,
        cryptoEngine = cryptoEngine,
        pqcEngine = pqcEngine,
        zkpEngine = zkpEngine,
        liteRtRuntime = liteRtRuntime,
        byokEngine = byokEngine
    )
}
