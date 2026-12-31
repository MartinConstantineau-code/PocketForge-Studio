package com.example.ui.components

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Sandboxed JavaScript bridge exposed as `window.ForgeLocal` inside generated offline apps.
 * Executes strictly on WebView's background bridge thread with parameterized local SQLite & RAG calls.
 */
class OfflineAppJsBridge(
    val projectId: Long,
    private val onListRecords: (tableName: String) -> String,
    private val onListRecordsV2: (tableName: String) -> String = { _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onAddRecord: (tableName: String, title: String, tag: String, status: String) -> Long,
    private val onToggleStatus: (tableName: String, id: Long) -> String,
    private val onDeleteRecord: (tableName: String, id: Long) -> Boolean,
    private val onClearCompleted: (tableName: String) -> Int,
    private val onSearchNotes: (query: String, collection: String) -> String,
    private val onAddRecordResult: (tableName: String, title: String, tag: String, status: String) -> String = { _, _, _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onToggleStatusResult: (tableName: String, id: Long) -> String = { _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onDeleteRecordResult: (tableName: String, id: Long) -> String = { _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onClearCompletedResult: (tableName: String) -> String = { _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onAddRecordV3: (tableName: String, title: String, tag: String, status: String, opId: String) -> String = { _, _, _, _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onToggleStatusV3: (tableName: String, id: Long, opId: String) -> String = { _, _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onDeleteRecordV3: (tableName: String, id: Long, opId: String) -> String = { _, _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onClearCompletedV3: (tableName: String, opId: String) -> String = { _, _ -> "{\"ok\":false,\"error\":\"unavailable\"}" },
    private val onPersistPendingOp: (opId: String, kind: String, table: String, payloadJson: String) -> String = { _, _, _, _ -> "{\"status\":\"unavailable\"}" },
    private val onListPendingOps: () -> String = { "[]" },
    private val onFinalizePendingOp: (opId: String) -> Unit = { _ -> },
    private val onOpOutcome: (opId: String) -> String = { _ -> "{\"committed\":false}" }
) {
    @JavascriptInterface
    fun listRecords(tableName: String): String = onListRecords(tableName)

    /**
     * Structured read (v2 contract): {"ok":true,"rows":[...]} or
     * {"ok":false,"error":"read_failed",...} — a failed read is never an empty success.
     */
    @JavascriptInterface
    fun listRecordsV2(tableName: String): String = onListRecordsV2(tableName)

    @JavascriptInterface
    fun addRecord(tableName: String, title: String, tag: String, status: String): Long =
        onAddRecord(tableName, title, tag, status)

    @JavascriptInterface
    fun toggleStatus(tableName: String, id: Long): String = onToggleStatus(tableName, id)

    @JavascriptInterface
    fun deleteRecord(tableName: String, id: Long): Boolean = onDeleteRecord(tableName, id)

    @JavascriptInterface
    fun clearCompleted(tableName: String): Int = onClearCompleted(tableName)

    @JavascriptInterface
    fun searchNotes(query: String, collection: String): String = onSearchNotes(query, collection)

    /**
     * Structured-result variants (v2 contract). Each returns a JSON object with
     * ok/error/message so generated apps can tell apart success, validation problems,
     * database errors and storage failures — and never report a false save.
     */
    @JavascriptInterface
    fun addRecordV2(tableName: String, title: String, tag: String, status: String): String =
        onAddRecordResult(tableName, title, tag, status)

    @JavascriptInterface
    fun toggleStatusV2(tableName: String, id: Long): String = onToggleStatusResult(tableName, id)

    @JavascriptInterface
    fun deleteRecordV2(tableName: String, id: Long): String = onDeleteRecordResult(tableName, id)

    @JavascriptInterface
    fun clearCompletedV2(tableName: String): String = onClearCompletedResult(tableName)

    /**
     * Exactly-once variants (v3 contract): each carries a stable operation id reused
     * across retries. The outcome is persisted atomically with the mutation itself,
     * so a replayed operation returns its recorded result without duplicating,
     * while two legitimate identical operations keep distinct ids.
     */
    @JavascriptInterface
    fun addRecordV3(tableName: String, title: String, tag: String, status: String, opId: String): String =
        onAddRecordV3(tableName, title, tag, status, opId)

    @JavascriptInterface
    fun toggleStatusV3(tableName: String, id: Long, opId: String): String =
        onToggleStatusV3(tableName, id, opId)

    @JavascriptInterface
    fun deleteRecordV3(tableName: String, id: Long, opId: String): String =
        onDeleteRecordV3(tableName, id, opId)

    @JavascriptInterface
    fun clearCompletedV3(tableName: String, opId: String): String =
        onClearCompletedV3(tableName, opId)

    /**
     * Durable pending-operation ledger (v4 contract). The runtime persists the
     * operation envelope BEFORE submitting the mutation; on recreation it lists
     * outstanding envelopes and reconciles them against recorded outcomes, so a
     * lost acknowledgement can never strand or duplicate the user's operation.
     */
    @JavascriptInterface
    fun persistPendingOp(opId: String, kind: String, table: String, payloadJson: String): String =
        onPersistPendingOp(opId, kind, table, payloadJson)

    @JavascriptInterface
    fun listPendingOps(): String = onListPendingOps()

    @JavascriptInterface
    fun finalizePendingOp(opId: String) = onFinalizePendingOp(opId)

    @JavascriptInterface
    fun opOutcome(opId: String): String = onOpOutcome(opId)

    /**
     * Round-7 §10 controlled test synchronization boundary. Inactive during normal
     * operation: a single reference comparison against a disarmed checkpoint. Only
     * externally orchestrated process-termination tests arm the checkpoint mechanism.
     */
    @JavascriptInterface
    fun testCheckpointHit(checkpoint: String) {
        com.example.data.local.MutationTestCheckpoints.hit(checkpoint)
    }
}

/**
 * 100% offline sandboxed runtime for executing ForgeLocal's generated standalone apps (`app/index.html`).
 *
 * Security & privacy guarantees:
 * - `blockNetworkLoads = true` and `blockNetworkImage = true` (0 external network sockets)
 * - `allowFileAccess = false` and `allowContentAccess = false`
 * - Blocks all external URL navigation via `WebViewClient`
 * - Bridges strictly to local parameterized SQLite CRUD and on-device Vector RAG search
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun OfflineAppRuntimeWebView(
    htmlContent: String,
    reloadKey: String,
    darkTheme: Boolean,
    bridge: OfflineAppJsBridge,
    allowParentScrollIntercept: Boolean = false,
    modifier: Modifier = Modifier
) {
    val rendererGeneration = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.key(bridge.projectId, rendererGeneration.intValue) {
        val injectedHtml = remember(htmlContent, darkTheme) {
            if (darkTheme && htmlContent.contains("<body>")) {
                htmlContent.replaceFirst("<body>", "<body class=\"dark\">")
            } else {
                htmlContent
            }
        }

        val webViewHolder = remember { arrayOfNulls<WebView>(1) }


        DisposableEffect(Unit) {
            onDispose {
                webViewHolder[0]?.let { wv ->
                    wv.removeJavascriptInterface("ForgeLocal")
                    wv.stopLoading()
                    wv.destroy()
                }
                webViewHolder[0] = null
            }
        }

        AndroidView(
            modifier = modifier.testTag("offline_app_runtime_webview"),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.apply {
                        javaScriptEnabled = true // Strictly local offline HTML with network loads blocked
                        domStorageEnabled = true
                        blockNetworkLoads = true
                        blockNetworkImage = true
                        allowFileAccess = false
                        allowContentAccess = false
                        @Suppress("DEPRECATION")
                        allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        allowUniversalAccessFromFileURLs = false
                        builtInZoomControls = false
                        displayZoomControls = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            // Block all external navigations inside offline generated apps
                            return true
                        }

                        @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.O)
                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: android.webkit.RenderProcessGoneDetail?
                        ): Boolean {
                            // Round-7 F-03: explicit renderer termination handling with
                            // diagnostics. Returning true means the application handles
                            // the termination — the dead WebView must never be used again.
                            val crashed = detail?.didCrash() == true
                            val mem = Runtime.getRuntime()
                            android.util.Log.w(
                                "OfflineRuntime",
                                "WebView renderer gone for project ${bridge.projectId}: " +
                                    "crashed=$crashed pid=${android.os.Process.myPid()} " +
                                    "heapUsedMb=${(mem.totalMemory() - mem.freeMemory()) / (1024 * 1024)} " +
                                    "— recreating runtime; durable operations reconcile from encrypted storage"
                            )
                            view?.removeJavascriptInterface("ForgeLocal")
                            view?.destroy()
                            if (webViewHolder[0] === view) webViewHolder[0] = null
                            // Trigger full recreation of the runtime WebView.
                            rendererGeneration.intValue += 1
                            return true
                        }
                    }
                    addJavascriptInterface(bridge, "ForgeLocal")
                    if (allowParentScrollIntercept) {
                        setOnTouchListener { v, event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                                    v.parent?.requestDisallowInterceptTouchEvent(false)
                            }
                            false
                        }
                    }
                    tag = reloadKey
                    loadDataWithBaseURL(
                        "https://project-${bridge.projectId}.invalid/",
                        injectedHtml,
                        "text/html",
                        "UTF-8",
                        null
                    )
                    webViewHolder[0] = this
                }
            },
            update = { webView ->
                if (webView.tag != reloadKey) {
                    webView.tag = reloadKey
                    webView.loadDataWithBaseURL(
                        "https://project-${bridge.projectId}.invalid/",
                        injectedHtml,
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
            }
        )
    }
}

/**
 * Full-screen standalone launcher overlay that runs any generated ForgeLocal app edge-to-edge
 * with its own UI, tabs, interactive tools, and live local SQLite persistence, plus a clean
 * top studio return bar.
 */
@Composable
fun FullScreenGeneratedAppOverlay(
    appName: String,
    htmlContent: String,
    reloadKey: String,
    darkTheme: Boolean,
    bridge: OfflineAppJsBridge,
    onEditCode: () -> Unit,
    onExit: () -> Unit
) {
    BackHandler(onBack = onExit)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("fullscreen_generated_app_overlay")
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    onClick = onExit,
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("exit_fullscreen_app_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Return to ForgeLocal Studio",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Studio",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.OfflinePin,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = appName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    onClick = onEditCode,
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("fullscreen_edit_code_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Code,
                            contentDescription = "Edit generated app code",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Edit",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            OfflineAppRuntimeWebView(
                htmlContent = htmlContent,
                reloadKey = reloadKey,
                darkTheme = darkTheme,
                bridge = bridge,
                allowParentScrollIntercept = false,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
