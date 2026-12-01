package vn.somay

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        Locale.setDefault(VIETNAMESE)
        val configuration = Configuration(newBase.resources.configuration).apply { setLocale(VIETNAMESE) }
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK),
        )
        setContent { SoMayTheme { SoMay() } }
    }
}

class BookViewModel(application: Application) : AndroidViewModel(application) {
    val store = BookStore(application)
    private val backup = Backup(application, store)
    val updater = Updater(application)
    val book = MutableStateFlow<Book?>(null)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var loadError by mutableStateOf(false)
        private set
    var pendingBackup by mutableStateOf<PendingBackup?>(null)
        private set
    var availableUpdate by mutableStateOf<UpdateInfo?>(null)
        private set
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    var downloadingUpdate by mutableStateOf(false)
        private set

    init {
        load()
        checkUpdatesQuietly()
    }

    fun load() {
        loadError = false
        viewModelScope.launch {
            try {
                store.changes.collect { book.value = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadError = true
            }
        }
    }

    fun task(
        failure: String,
        success: String? = null,
        after: () -> Unit = {},
        action: suspend () -> Unit,
    ) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val refreshed = withContext(Dispatchers.IO) {
                    action()
                    store.snapshot()
                }
                book.value = refreshed
                after()
                message = success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = if (error is IllegalArgumentException && error.message != null) error.message else failure
            } finally {
                busy = false
            }
        }
    }

    fun export(uri: Uri) = task("Chưa lưu được bản sao. Hãy thử chọn nơi lưu khác.", "Đã lưu bản sao.") {
        backup.write(uri)
    }

    fun inspect(uri: Uri) {
        pendingBackup?.archive?.delete()
        pendingBackup = null
        var preview: PendingBackup? = null
        task("Không đọc được bản sao.", after = { pendingBackup = preview }) {
            preview = backup.preview(uri)
        }
    }

    fun restore(pending: PendingBackup, after: () -> Unit) =
        task("Chưa khôi phục được. Sổ trên máy vẫn còn.", "Đã khôi phục sổ và ảnh.", after = {
            pendingBackup = null
            after()
        }) { backup.restore(pending) }

    fun cancelRestore() {
        pendingBackup?.archive?.delete()
        pendingBackup = null
    }

    override fun onCleared() {
        pendingBackup?.archive?.delete()
        pendingBackup = null
    }

    fun csv(uri: Uri, month: YearMonth,client:Boolean) = task("Chưa xuất được bảng tháng.", "Đã xuất bảng tháng.") {
        val output = getApplication<Application>().contentResolver.openOutputStream(uri)
            ?: error("Không mở được tệp.")
        output.bufferedWriter(Charsets.UTF_8).use { it.write(store.snapshot().forSource(client).ledgerCsv(month,client)) }
    }

    fun dismissMessage() { message = null }

    private fun checkUpdatesQuietly() {
        if (!updater.isConfigured()) return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { updater.checkForUpdate() } }
                .getOrNull()
                ?.let { availableUpdate = it }
        }
    }

    fun checkUpdates() {
        if (busy || downloadingUpdate) return
        if (!updater.isConfigured()) {
            message = "Chưa gắn địa chỉ máy chủ cập nhật (somay.updateUrl)."
            return
        }
        busy = true
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.IO) { updater.checkForUpdate() }
                availableUpdate = found
                if (found == null) message = "Bạn đang dùng phiên bản mới nhất (${BuildConfig.VERSION_NAME})."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message?.takeIf { error is IllegalArgumentException }
                    ?: "Không kiểm tra được cập nhật. Hãy thử lại khi có mạng."
            } finally {
                busy = false
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val info = availableUpdate ?: return
        if (busy || downloadingUpdate) return
        downloadingUpdate = true
        updateProgress = null
        viewModelScope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    updater.downloadAndVerify(info) { progress ->
                        updateProgress = progress
                    }
                }
                val started = updater.installApk(apkFile)
                if (!started) {
                    message = "Hãy bật \"Cho phép cài ứng dụng từ nguồn này\" cho Sổ May rồi quay lại bấm Cài đặt."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message?.takeIf { error is IllegalArgumentException || error is IllegalStateException }
                    ?: "Chưa tải được bản cập nhật."
            } finally {
                downloadingUpdate = false
                updateProgress = null
            }
        }
    }

    fun dismissUpdatePrompt() {
        if (!downloadingUpdate) availableUpdate = null
    }
}

private enum class Section(val label: String, val icon: ImageVector) {
    Receipts("Nhận hàng", Icons.Default.AddCircle),
    Day("Ghi may", Icons.Default.Edit),
    Return("Trả hàng", Icons.AutoMirrored.Filled.Send),
    Month("Tổng kết", Icons.Default.DateRange),
}

@Composable
private fun SoMay(model: BookViewModel = viewModel()) {
    val book by model.book.collectAsStateWithLifecycle()
    var client by rememberSaveable { mutableStateOf(false) }
    var csvClient by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf(Section.Day) }
    var page by rememberSaveable { mutableStateOf("main") }
    var receiptId by rememberSaveable { mutableLongStateOf(0L) }
    var receiptBack by rememberSaveable { mutableStateOf("main") }
    var historyEditKey by rememberSaveable { mutableStateOf("") }
    var historyEditClient by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var monthValue by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var csvMonth by rememberSaveable { mutableStateOf(monthValue) }
    val month = YearMonth.parse(monthValue)
    val context = androidx.compose.ui.platform.LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) model.export(it)
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.inspect(it)
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        if (it != null) model.csv(it, YearMonth.parse(csvMonth),csvClient)
    }

    fun back() {
        page = when (page) {
            "receipt" -> receiptBack
            "receipt-edit" -> if (receiptId == 0L) "main" else "receipt"
            "history-edit" -> "history"
            "history" -> "main"
            else -> "main"
        }
    }

    fun showReceipt(id: Long) {
        receiptId = id
        receiptBack = page
        page = "receipt"
    }

    BackHandler(enabled = page != "main" && page != "receipt-edit") { if (!model.busy) back() }
    LaunchedEffect(model.message) {
        model.message?.let {
            snackbar.showSnackbar(it, duration = SnackbarDuration.Short)
            model.dismissMessage()
        }
    }
    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = Paper,
        topBar = {
            Surface(color = Paper) {
                Row(
                    Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (page != "main" && page != "receipt-edit") {
                        IconButton(onClick = { if (!model.busy) back() }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    if (page == "main") {
                        Image(
                            painterResource(R.drawable.somay_mark),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        when (page) {
                            "history" -> "Lịch sử"
                            "backup" -> "Sao lưu & Cập nhật"
                            else -> "Sổ May"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (page == "main") {
                        val hasUpdate = model.availableUpdate != null
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (hasUpdate) UrgentInk else SoftGreen,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { if (!model.busy) page = "backup" },
                        ) {
                            Text(
                                if (hasUpdate) "Có bản mới" else "Sao lưu",
                                color = if (hasUpdate) SurfaceWhite else Green,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SurfaceWhite,
                            border = BorderStroke(1.dp, Rule),
                            shadowElevation = 1.dp,
                        ) {
                            IconButton(
                                onClick = { if (!model.busy) page = "history" },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.List,
                                    contentDescription = "Lịch sử",
                                    tint = Green,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (page == "main") {
                Surface(
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                    color = SurfaceWhite,
                    border = BorderStroke(1.dp, Rule),
                    shadowElevation = 8.dp,
                ) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (tab in Section.entries) {
                            val selected = section == tab
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) Green else androidx.compose.ui.graphics.Color.Transparent,
                                shadowElevation = if (selected) 2.dp else 0.dp,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        if (!model.busy) {
                                            if (tab == Section.Month && section != Section.Month) {
                                                monthValue = YearMonth.from(LocalDate.ofEpochDay(day)).toString()
                                            }
                                            section = tab
                                        }
                                    },
                            ) {
                                Column(
                                    Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Icon(
                                        tab.icon,
                                        contentDescription = null,
                                        tint = if (selected) SurfaceWhite else SecondaryInk,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    Text(
                                        tab.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) SurfaceWhite else SecondaryInk,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            val current = book
            if (current == null || model.loadError) {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (model.loadError) {
                        Text("Chưa mở được sổ.")
                        TextButton(onClick = model::load) { Text("Thử lại") }
                    } else {
                        CircularProgressIndicator()
                    }
                }
            } else {
                when (page) {
                    "main" -> Column {
                        if (section == Section.Month) {
                            PeriodBar("Tháng trước", "Tháng sau", { monthValue = month.minusMonths(1).toString() }, { monthValue = month.plusMonths(1).toString() }, month < YearMonth.now()) {
                                TextButton(onClick = { pickDate(context, month.atDay(1).toEpochDay()) { monthValue = YearMonth.from(LocalDate.ofEpochDay(it)).toString() } }) {
                                    Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Tháng ${month.monthValue}/${month.year}", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else {
                            val today = LocalDate.now().toEpochDay()
                            PeriodBar("Ngày trước", "Ngày sau", { day-- }, { day++ }, day < today) {
                                TextButton(onClick = { pickDate(context, day) { day = it } }) {
                                    Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    val prefix = if (day == today) "Hôm nay · " else ""
                                    Text("$prefix${fullDate(day)}", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        SourceSwitcher(client = client, onSelect = { client = it })
                        val scoped = remember(current, client) { current.forSource(client) }
                        key(client, section, day, monthValue) {
                            if (section == Section.Receipts) {
                                ReceiptsScreen(scoped, day = day, onNew = { receiptId = 0; page = "receipt-edit" }, onReceipt = ::showReceipt)
                            } else {
                                LedgerScreen(
                                    book = scoped,
                                    section = section.label,
                                    client = client,
                                    day = day,
                                    month = month,
                                    model = model,
                                    onReceipt = ::showReceipt,
                                    onMonth = { monthValue = it.toString() },
                                    onExport = {
                                        csvMonth = monthValue
                                        csvClient = client
                                        saveCsv.launch("so-may-" + (if (client) "khach" else "cua-hang") + "-" + month + ".csv")
                                    },
                                )
                            }
                        }
                    }
                    "history" -> Column {
                        PeriodBar("Tháng trước", "Tháng sau", { monthValue = month.minusMonths(1).toString() }, { monthValue = month.plusMonths(1).toString() }, month < YearMonth.now()) {
                            TextButton(onClick = { pickDate(context, month.atDay(1).toEpochDay()) { monthValue = YearMonth.from(LocalDate.ofEpochDay(it)).toString() } }) {
                                Text("Tháng " + month.monthValue + "/" + month.year)
                            }
                        }
                        SourceSwitcher(client = client, onSelect = { client = it })
                        val scoped = remember(current, client) { current.forSource(client) }
                        key(client, monthValue) {
                            HistoryScreen(scoped, month, model, onReceipt = ::showReceipt, onEdit = { rowKey ->
                                historyEditKey = rowKey
                                historyEditClient = client
                                page = "history-edit"
                            })
                        }
                    }
                    "history-edit" -> key(historyEditKey, historyEditClient, monthValue) {
                        HistoryEditScreen(
                            book = current.forSource(historyEditClient),
                            rowKey = historyEditKey,
                            month = month,
                            client = historyEditClient,
                            model = model,
                            onBack = ::back,
                        )
                    }
                    "receipt-edit" -> key(receiptId) {
                        val editingReceipt = if (receiptId == 0L) null else current.receiptsById[receiptId]
                        val editClient = editingReceipt?.client ?: client
                        val editBook = remember(current, editClient) { current.forSource(editClient) }
                        ReceiptEditor(editBook, receiptId, model.store, model.busy, onBack = ::back, initialDay = day, client = editClient,
                            onSave = { date, lines, photos ->
                                val id = receiptId
                                model.task("Chưa lưu được phiếu nhận.", "Đã lưu phiếu nhận.", ::back) {
                                    model.store.saveReceipt(id, date, lines, photos, editClient)
                                }
                            },
                        )
                    }
                    "receipt" -> ReceiptDetail(current, receiptId, model.store,
                        onEdit = { page = "receipt-edit" },
                        onDelete = {
                            model.task("Chưa xóa được phiếu nhận.", "Đã xóa phiếu nhận.", ::back) {
                                model.store.deleteReceipt(receiptId)
                            }
                        },
                    )
                    "backup" -> BackupScreen(
                        book = current,
                        busy = model.busy || model.downloadingUpdate,
                        updateConfigured = model.updater.isConfigured(),
                        availableUpdate = model.availableUpdate,
                        downloadingUpdate = model.downloadingUpdate,
                        updateProgress = model.updateProgress,
                        hasReadyApk = model.availableUpdate?.let { model.updater.readyApk(it) != null } == true,
                        onExport = { saveBackup.launch("so-may-${LocalDate.now()}.zip") },
                        onImport = { openBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        onCheckUpdate = model::checkUpdates,
                        onInstallUpdate = model::downloadAndInstallUpdate,
                    )
                }
            }
            if (model.busy || model.downloadingUpdate) {
                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }

    model.pendingBackup?.let { pending ->
        Confirm(
            "Khôi phục bản sao?",
            "Bản sao có ${number(pending.book.receipts.size)} phiếu, ${number(pending.book.entries.size)} ghi chép và ${number(pending.book.photos.size)} ảnh. Sổ hiện tại sẽ được thay bằng bản sao này.",
            "Khôi phục",
            onConfirm = {
                model.restore(pending) {
                    client = false
                    page = "main"
                }
            },
            onCancel = model::cancelRestore,
            enabled = !model.busy,
        )
    }
}

@Composable
private fun SourceSwitcher(client: Boolean, onSelect: (Boolean) -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, Rule),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(false, true).forEach { customer ->
                val active = client == customer
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) Green else androidx.compose.ui.graphics.Color.Transparent,
                    shadowElevation = if (active) 1.dp else 0.dp,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(customer) },
                ) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (customer) "Hàng khách" else "Hàng cửa hàng",
                            color = if (active) SurfaceWhite else SecondaryInk,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupScreen(
    book: Book,
    busy: Boolean,
    updateConfigured: Boolean,
    availableUpdate: UpdateInfo?,
    downloadingUpdate: Boolean,
    updateProgress: Float?,
    hasReadyApk: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
) {
    Screen {
        Heading("Sao lưu & Cập nhật")
        PaperBox {
            Subheading("Sao lưu dữ liệu")
            Text("${number(book.receipts.size)} phiếu nhận · ${number(book.entries.size)} ghi chép · ${number(book.photos.size)} ảnh")
            Text("Lưu một tệp chứa sổ và ảnh vào nơi bạn chọn. Dùng tệp này để chuyển sổ sang điện thoại mới.", color = SecondaryInk)
            PrimaryAction("Tạo bản sao", onClick = onExport, enabled = !busy)
            SecondaryAction("Khôi phục từ tệp", onClick = onImport, enabled = !busy)
        }
        PaperBox {
            Subheading("Phiên bản ứng dụng")
            Text("Đang cài đặt: ${BuildConfig.VERSION_NAME} (mã ${BuildConfig.VERSION_CODE})")
            if (availableUpdate != null) {
                Text(
                    "Có bản mới: ${availableUpdate.versionName} (mã ${availableUpdate.versionCode})",
                    color = Green,
                    fontWeight = FontWeight.SemiBold,
                )
                if (availableUpdate.notes.isNotBlank()) {
                    Hint(availableUpdate.notes)
                }
                if (downloadingUpdate) {
                    val percent = updateProgress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
                    Text("Đang tải bản cập nhật$percent…", color = SecondaryInk)
                    if (updateProgress != null) {
                        LinearProgressIndicator(progress = { updateProgress }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                PrimaryAction(
                    label = if (hasReadyApk) "Cài đặt bản cập nhật" else "Tải & cài đặt ngay",
                    onClick = onInstallUpdate,
                    enabled = !busy,
                )
            } else {
                Hint(
                    if (updateConfigured) "Kiểm tra và nâng cấp trực tiếp trên điện thoại mà không mất dữ liệu."
                    else "Chưa gắn địa chỉ phát hành GitHub Releases trong gradle.properties.",
                )
                SecondaryAction("Kiểm tra cập nhật", onClick = onCheckUpdate, enabled = !busy)
            }
        }
    }
}
