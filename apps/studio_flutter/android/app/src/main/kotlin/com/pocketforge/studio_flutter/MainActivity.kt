package com.pocketforge.studio_flutter

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import java.util.concurrent.ConcurrentHashMap

private data class NativeOperation(
    var active: Boolean,
    var cancelled: Boolean,
)

private class AndroidCapabilityApiImpl : AndroidCapabilityApi {
    private val operations = ConcurrentHashMap<String, NativeOperation>()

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

    override fun beginCancellableOperation(operationId: String): String {
        val previous = operations.putIfAbsent(operationId, NativeOperation(active = true, cancelled = false))
        if (previous?.active == true) {
            throw FlutterError("operation_conflict", "Operation is already active.", operationId)
        }
        operations[operationId] = NativeOperation(active = true, cancelled = false)
        return operationId
    }

    override fun cancelOperation(operationId: String): Boolean {
        val operation = operations[operationId] ?: return false
        operation.cancelled = true
        operation.active = false
        return true
    }

    override fun operationStatus(operationId: String): OperationStatus {
        val operation = operations[operationId] ?: NativeOperation(active = false, cancelled = false)
        return OperationStatus(
            operationId = operationId,
            active = operation.active,
            cancelled = operation.cancelled,
        )
    }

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
}

class MainActivity : FlutterActivity() {
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        AndroidCapabilityApi.setUp(
            flutterEngine.dartExecutor.binaryMessenger,
            AndroidCapabilityApiImpl(),
        )
    }
}
