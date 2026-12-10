package com.geekplay

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import com.geekplay.ui.host.HostHeadUnitCheckView
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.R as HostR
import com.geekplay.ui.host.showHostCheckDownload
import com.geekplay.ui.host.showHostCheckExport
import com.geekplay.ui.host.showHostDiagnosticReport
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.Closeable
import java.io.File
import java.net.Inet4Address
import java.util.UUID
import kotlin.concurrent.thread

internal class HeadUnitCheckController(
    private val activity: ComponentActivity,
    private val readReport: () -> HeadUnitCheckReport,
    private val logEnvironment: () -> SessionLogEnvironment,
) : Closeable {
    private val logExport = SessionLogExport(sessionLogDirectory(activity), File(activity.cacheDir, "head-unit-check"))
    private val reportUpload = DiagnosticReportUpload.configured()
    private var page: HostHeadUnitCheckView? = null
    private var report: HeadUnitCheckReport? = null
    private var exportDialog: Dialog? = null
    private var reportDialog: Dialog? = null
    private var listener: HeadUnitDiagnosticDownload? = null
    private var underlyingAccessibility: Map<View, Int> = emptyMap()
    private var pendingFile: File? = null
    private var preparingExport = false
    private var requestPage: HostHeadUnitCheckView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = closePage()
    }
    val isOpen: Boolean get() = page != null

    private val filePicker = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = pendingFile.also { pendingFile = null } ?: return@registerForActivityResult
        if (result.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data?.takeIf { DocumentsContract.isDocumentUri(activity, it) }
        if (uri == null) {
            toast(HostR.string.host_check_export_failed)
            return@registerForActivityResult
        }
        thread(name = "GeekPlay diagnostic export") {
            val saved = runCatching {
                file.inputStream().use { input ->
                    checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { input.copyTo(it) }
                }
            }.isSuccess
            activity.runOnUiThread {
                if (!activity.isDestroyed) toast(if (saved) HostR.string.host_check_saved else HostR.string.host_check_export_failed)
            }
        }
    }

    private var onNetworkPermissionResult: ((Boolean) -> Unit)? = null
    private val localNetwork = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = onNetworkPermissionResult.also { onNetworkPermissionResult = null }
        if (requestPage === page) action?.invoke(granted)
        requestPage = null
    }

    fun open(
        root: FrameLayout,
        palette: HostSettingsPalette,
        fromConnectionStatus: Boolean,
        returnToProjection: () -> Unit,
        openConnectionSettings: () -> Unit,
        configure: (() -> Unit)? = null,
        optimizeSmoothness: (() -> Unit)? = null,
    ) {
        if (isOpen) return
        val current = readReport().also { report = it }
        val view = HostHeadUnitCheckView(
            activity, palette, current.screen,
            fromConnectionStatus = fromConnectionStatus,
            onBack = ::closePage,
            onRefresh = ::refresh,
            onReturnToProjection = if (fromConnectionStatus) ({ closePage(); returnToProjection() }) else null,
            onOpenConnectionSettings = { closePage(); openConnectionSettings() },
            onExport = { prepareLogExport(palette) },
            onConfigure = configure,
            onOptimizeSmoothness = optimizeSmoothness,
        )
        page = view
        underlyingAccessibility = (0 until root.childCount).map(root::getChildAt)
            .associateWith { it.importantForAccessibility }
        underlyingAccessibility.keys.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(view, activity.getString(HostR.string.host_check_title))
        view.requestFocus()
        activity.onBackPressedDispatcher.addCallback(back)
    }

    fun refresh() {
        val view = page ?: return
        val next = readReport().also { report = it }
        view.render(next.screen)
    }

    /** Exports the session log from the diagnostics settings group without opening the check page. */
    fun exportSessionLog(palette: HostSettingsPalette) {
        prepareLogExport(palette, origin = null)
    }

    private fun prepareLogExport(
        palette: HostSettingsPalette,
        origin: HostHeadUnitCheckView? = page,
    ) {
        if (preparingExport) return
        preparingExport = true
        val environment = logEnvironment()
        thread(name = "GeekPlay session log export") {
            val result = runCatching { logExport.prepare(environment) }
            activity.runOnUiThread {
                preparingExport = false
                if ((origin != null && page !== origin) ||
                    !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) return@runOnUiThread
                result.fold(
                    onSuccess = { file ->
                        if (file == null) toast(HostR.string.host_check_no_session_log)
                        else showExportOptions(palette, file)
                    },
                    onFailure = { toast(HostR.string.host_check_export_failed) },
                )
            }
        }
    }

    private fun showExportOptions(palette: HostSettingsPalette, file: File, allowDownload: Boolean = true) {
        refresh()
        closeExport()
        val address = if (allowDownload) lanAddress(activity, report?.downloadAddress) else null
        val save = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = DIAGNOSTIC_MIME
            putExtra(Intent.EXTRA_TITLE, SESSION_LOG_FILENAME)
        }
        exportDialog = showHostCheckExport(activity, palette,
            onDownload = address?.let { {
                ensureDownloadPermission { granted ->
                    if (granted) openDownload(palette, file)
                    else {
                        toast(HostR.string.host_check_local_network_denied)
                        showExportOptions(palette, file, allowDownload = false)
                    }
                }
            } },
            onSave = if (canLaunch(save)) ({ saveFile(save, file) }) else null,
            onShare = if (canLaunch(shareRequest())) ({ shareFile(file) }) else null,
            onReport = reportUpload?.let { uploader -> { openReport(palette, file, allowDownload, uploader) } },
        )
    }

    private fun openReport(palette: HostSettingsPalette, file: File, allowDownload: Boolean, uploader: DiagnosticReportUpload) {
        val origin = page
        thread(name = "GeekPlay report attachment") {
            val attachment = runCatching { latestDiagnosticReportLog(file) }
            activity.runOnUiThread {
                if ((origin != null && page !== origin) ||
                    exportDialog?.isShowing == true || reportDialog?.isShowing == true ||
                    !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@runOnUiThread
                if (attachment.isFailure) {
                    toast(HostR.string.host_check_export_failed)
                    showExportOptions(palette, file, allowDownload)
                    return@runOnUiThread
                }
                val log = attachment.getOrNull()
                var previousInput: Pair<String, String?>? = null
                var requestId = UUID.randomUUID()
                reportDialog = showHostDiagnosticReport(activity, palette, log?.text, log?.shortened == true,
                    onBack = { showExportOptions(palette, file, allowDownload) },
                    onSubmit = { description, email, completion ->
                        val input = description to email
                        if (previousInput != null && previousInput != input) requestId = UUID.randomUUID()
                        previousInput = input
                        val id = requestId
                        thread(name = "GeekPlay report submission") {
                            val receipt = runCatching { uploader.submit(id, description, email, log?.text) }.getOrNull()
                            activity.runOnUiThread { completion(receipt) }
                        }
                    },
                ).also { dialog ->
                    dialog.setOnDismissListener { if (reportDialog === dialog) reportDialog = null }
                }
            }
        }
    }

    private fun ensureDownloadPermission(action: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(activity,
            Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPage = page
            onNetworkPermissionResult = action
            localNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else action(true)
    }

    private fun openDownload(palette: HostSettingsPalette, file: File) {
        val address = lanAddress(activity, report?.downloadAddress)
        if (address == null) {
            toast(HostR.string.host_check_no_network)
            showExportOptions(palette, file, allowDownload = false)
            return
        }
        val download = runCatching { HeadUnitDiagnosticDownload(address, file) }.getOrNull()
        if (download == null) {
            toast(HostR.string.host_check_export_failed)
            showExportOptions(palette, file, allowDownload = false)
            return
        }
        val dialog = try {
            showHostCheckDownload(activity, palette, qrBitmap(download.url), download.url) {
                closeExport()
                showExportOptions(palette, file)
            }
        } catch (failure: Exception) {
            download.close()
            toast(HostR.string.host_check_export_failed)
            return
        }
        listener = download
        val expire = Runnable { if (listener === download) closeExport() }
        dialog.setOnDismissListener {
            handler.removeCallbacks(expire)
            download.close()
            if (listener === download) listener = null
            if (exportDialog === dialog) exportDialog = null
        }
        exportDialog = dialog
        handler.postDelayed(expire, EXPORT_DURATION)
    }

    private fun saveFile(intent: Intent, file: File) {
        pendingFile = file
        launchOrReport { filePicker.launch(intent) }.onFailure { pendingFile = null }
    }

    private fun shareFile(file: File) {
        launchOrReport {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
            val intent = shareRequest().apply {
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("GeekPlay diagnostics", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(intent, activity.getString(HostR.string.host_check_export)))
        }
    }

    private fun shareRequest() = Intent(Intent.ACTION_SEND).setType(DIAGNOSTIC_MIME)
    private fun canLaunch(intent: Intent) = intent.resolveActivity(activity.packageManager) != null
    private fun launchOrReport(action: () -> Unit) = runCatching(action).onFailure { toast(HostR.string.host_check_export_failed) }
    private fun toast(id: Int) = Toast.makeText(activity, id, Toast.LENGTH_SHORT).show()

    fun closeExport() {
        listener?.close()
        listener = null
        exportDialog?.dismiss()
        exportDialog = null
    }

    fun closePage() {
        closeExport()
        reportDialog?.dismiss()
        reportDialog = null
        page?.let {
            it.dismissDetails()
            (it.parent as? FrameLayout)?.removeView(it)
        }
        page = null
        underlyingAccessibility.forEach { (view, oldValue) -> view.importantForAccessibility = oldValue }
        underlyingAccessibility = emptyMap()
        report = null
        requestPage = null
        onNetworkPermissionResult = null
        back.remove()
    }

    override fun close() {
        closePage()
        pendingFile = null
        filePicker.unregister()
        localNetwork.unregister()
    }

    private companion object {
        const val DIAGNOSTIC_MIME = "text/plain"
        const val EXPORT_DURATION = 5 * 60_000L
    }
}

@Suppress("DEPRECATION") // One-shot survey across local networks; default-network info can be cellular.
private fun lanAddress(context: Context, projection: Inet4Address?): Inet4Address? {
    if (projection?.isSiteLocalAddress == true) return projection
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
    return manager.allNetworks.firstNotNullOfOrNull { network ->
        val capabilities = manager.getNetworkCapabilities(network) ?: return@firstNotNullOfOrNull null
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) return@firstNotNullOfOrNull null
        manager.getLinkProperties(network)?.linkAddresses?.mapNotNull { it.address as? Inet4Address }
            ?.firstOrNull { it.isSiteLocalAddress }
    }
}

internal fun qrBitmap(url: String): Bitmap {
    // Scale the minimum matrix to retain the QR quiet zone without adding centering padding.
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0)
    val pixelsPerModule = 8
    val size = matrix.width * pixelsPerModule
    val pixels = IntArray(size * size) { index ->
        val x = (index % size) / pixelsPerModule
        val y = (index / size) / pixelsPerModule
        if (matrix[x, y]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
