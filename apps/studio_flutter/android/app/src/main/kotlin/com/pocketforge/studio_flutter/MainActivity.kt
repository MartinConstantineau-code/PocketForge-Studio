package com.pocketforge.studio_flutter

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

private class AndroidCapabilityApiImpl(
    private val registry: AndroidOperationRegistry = AndroidOperationRegistry(),
) : AndroidCapabilityApi {
    override fun getPlatformCapability(): PlatformCapability =
        PlatformCapability(
            platform = "android",
            secureKeyStore = true,
            scopedFilesystem = true,
            backgroundExecution = true,
            nativeCompilation = false,
            limitation =
                "Android can run Studio integrations, but unrestricted native compilation and " +
                    "arbitrary process execution are platform-limited and remain experimental.",
        )

    override fun beginCancellableOperation(operationId: String): String = registry.begin(operationId)

    override fun completeOperation(operationId: String): Boolean = registry.complete(operationId)

    override fun cancelOperation(operationId: String): Boolean = registry.cancel(operationId)

    override fun operationStatus(operationId: String): OperationStatus = registry.status(operationId)

    override fun cleanupFinishedOperations(): Long = registry.cleanupFinished()

    override fun expireStaleOperations(): Long = registry.expireStale()

    override fun requireCapability(capability: String) {
        when (capability) {
            "secure_key_store", "scoped_filesystem", "background_execution" -> Unit
            else -> throw FlutterError(
                "unsupported_capability",
                "Capability is not supported by the Android foundation bridge.",
                capability,
            )
        }
    }

    fun shutdown() = registry.shutdown()
}

class MainActivity : FlutterActivity() {
    private var capabilityApi: AndroidCapabilityApiImpl? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val api = AndroidCapabilityApiImpl()
        capabilityApi = api
        AndroidCapabilityApi.setUp(
            flutterEngine.dartExecutor.binaryMessenger,
            api,
        )
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        capabilityApi?.shutdown()
        AndroidCapabilityApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        capabilityApi = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
