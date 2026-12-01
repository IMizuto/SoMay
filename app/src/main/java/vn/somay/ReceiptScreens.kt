package vn.somay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ReceiptsScreen(book: Book, day: Long, onNew: () -> Unit, onReceipt: (Long) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val dayCount = remember(book.receipts, day) { book.receipts.count { it.date == day } }
    val sourceReceipts = if (showAll) book.receipts else book.receipts.filter { it.date == day }
    val query = search.trim()
    val visible = sourceReceipts.filter { receipt ->
        if (query.isEmpty()) true
        else receipt.id.toString() == query || book.linesByReceipt[receipt.id].orEmpty().any {
            "${it.kind} ${it.size}".contains(query, ignoreCase = true)
        }
    }.sortedWith(
        compareByDescending<Receipt> { receipt ->
            book.linesByReceipt[receipt.id].orEmpty().any { it.urgent && book.done(it.id) < it.planned }
        }.thenByDescending(Receipt::date).thenByDescending(Receipt::id),
    )
    Screen {
        PrimaryAction("Thêm hàng nhận", onNew)
        if (book.receipts.isEmpty()) {
            Hint("Ghi lại mẫu hàng, size, số cần làm và đơn giá khi nhận hàng.")
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Green,
                    selectedLabelColor = SurfaceWhite,
                    containerColor = SurfaceWhite,
                    labelColor = SecondaryInk,
                )
                FilterChip(
                    selected = !showAll,
                    onClick = { showAll = false },
                    label = { Text("Ngày ${shortDate(day)} ($dayCount)") },
                    colors = chipColors,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                )
                FilterChip(
                    selected = showAll,
                    onClick = { showAll = true },
                    label = { Text("Tất cả (${book.receipts.size})") },
                    colors = chipColors,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                )
            }
            if (showAll || sourceReceipts.size > 4) {
                FormField("Tìm tên mẫu hoặc size", search, { search = it })
            }
            if (visible.isEmpty()) {
                Hint(
                    if (!showAll && query.isEmpty()) "Chưa có hàng nhận trong ngày ${fullDate(day)}."
                    else "Không tìm thấy hàng nhận.",
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (receipt in visible) {
                    val lines = book.linesByReceipt[receipt.id].orEmpty()
                    val finished = lines.sumOf { book.done(it.id) }
                    val planned = lines.sumOf { it.planned.toLong() }
                    val remaining = lines.sumOf { (it.planned - book.done(it.id)).coerceAtLeast(0) }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onReceipt(receipt.id) },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        color = SurfaceWhite,
                        border = androidx.compose.foundation.BorderStroke(1.dp, Rule),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    lines.joinToString(", ") { "${it.kind} (${sizeLabel(it.size)})" },
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Hint("Nhận ${fullDate(receipt.date)} · ${number(finished)}/${number(planned)} đã may · Còn ${number(remaining)}")
                            }
                            if (lines.any { it.urgent && book.done(it.id) < it.planned }) UrgentMark()
                            Text("›", color = Green, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReceiptDetail(book: Book, id: Long, store: BookStore, onEdit: () -> Unit, onDelete: () -> Unit) {
    val receipt = book.receiptsById[id]
    var deleting by rememberSaveable(id) { mutableStateOf(false) }
    val lines = book.linesByReceipt[id].orEmpty()
    Screen {
        Heading(if (receipt == null) "Hàng nhận" else "Hàng nhận ${fullDate(receipt.date)}")
        if (receipt == null) {
            Hint("Lần nhận hàng này không còn trong sổ.")
        } else {
            val format = java.text.SimpleDateFormat("HH:mm · dd/MM/yyyy", VIETNAMESE)
            Hint(receipt.created?.let { "Ghi sổ lúc " + format.format(java.util.Date(it)) } ?: "Bản ghi cũ chưa có giờ ghi")
            receipt.edited?.let { Hint("Sửa gần nhất lúc " + format.format(java.util.Date(it))) }
            PrimaryAction("Sửa thông tin nhận hàng", onEdit)
            for (line in lines) {
                PaperBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(line.kind, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (line.urgent) UrgentMark()
                    }
                    val priceText = when {
                        line.price > 0L -> "${money(line.price)}/món"
                        receipt.client -> "Ghi tiền khi trả"
                        else -> money(0)
                    }
                    Hint("${sizeLabel(line.size)} · $priceText")
                    val done = book.done(line.id)
                    Text("Đã may ${number(done)}/${number(line.planned)} món")
                    val remaining = line.planned - done
                    Hint(if (remaining < 0) "Vượt ${number(-remaining)} món" else "Còn ${number(remaining)} món")
                    if (line.note.isNotBlank()) Text(line.note)
                }
            }
            val photos = book.photosByReceipt[id].orEmpty()
            if (photos.isNotEmpty()) {
                Subheading("Ảnh đã lưu")
                for (photo in photos) ReceiptPicture(store.photo(photo.filename))
            }
            if (lines.none { l -> l.id in book.entriesByLine || book.reports.any { it.lineId==l.id } || book.deliveries.any { it.lineId==l.id } }) {
                TextButton(onClick = { deleting = true }) { Text("Xóa phiếu") }
            } else Hint("Để xóa phiếu này, hãy xóa các mục liên quan trong Lịch sử trước.")
        }
    }
    if (deleting) Confirm("Xóa phiếu nhận?", "Phiếu và ảnh đính kèm sẽ được xóa khỏi sổ.", "Xóa phiếu",
        onConfirm = { deleting = false; onDelete() }, onCancel = { deleting = false })
}

private data class LineDraft(
    val id: Long,
    val kind: String = "",
    val size: String = "",
    val planned: String = "",
    val price: String = "",
    val note: String = "",
    val urgent: Boolean = false,
    val category: String = "",
)

private val lineSaver = listSaver<List<LineDraft>, Any>(
    save = { rows -> rows.flatMap { listOf(it.id, it.kind, it.size, it.planned, it.price, it.note, it.urgent,it.category) } },
    restore = { values -> values.chunked(8).map {
        LineDraft(it[0] as Long, it[1] as String, it[2] as String, it[3] as String, it[4] as String, it[5] as String, it[6] as Boolean,it[7] as String)
    } },
)

@Composable
fun ReceiptEditor(
    book: Book,
    id: Long,
    store: BookStore,
    busy: Boolean,
    onBack: () -> Unit,
    initialDay: Long, client: Boolean,
    onSave: (Long, List<ReceiptLine>, List<String>) -> Unit,
) {
    val originalDate = book.receiptsById[id]?.date ?: initialDay
    val originalLines = book.linesByReceipt[id].orEmpty().map {
        LineDraft(
            it.id,
            it.kind,
            it.size,
            it.planned.toString(),
            if (client && it.price == 0L) "" else it.price.toString(),
            it.note,
            it.urgent,
            it.categoryName.orEmpty(),
        )
    }.ifEmpty { listOf(LineDraft(-1)) }
    val originalPhotos = book.photosByReceipt[id].orEmpty().map(ReceiptPhoto::filename)
    var date by rememberSaveable { mutableLongStateOf(originalDate) }
    var drafts by rememberSaveable(stateSaver = lineSaver) { mutableStateOf(originalLines) }
    var images by rememberSaveable { mutableStateOf(ArrayList(originalPhotos)) }
    var pendingPicture by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingName by rememberSaveable { mutableStateOf<Long?>(null) }
    var problem by rememberSaveable { mutableStateOf("") }
    var discarding by rememberSaveable { mutableStateOf(false) }
    var changingPrice by rememberSaveable { mutableStateOf(false) }
    var copyingImage by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val knownNames = book.lines.map { it.kind }.distinctBy { it.lowercase(VIETNAMESE) }
        .sortedWith(java.text.Collator.getInstance(VIETNAMESE))
    val changed = date != originalDate || drafts != originalLines || images != originalPhotos
    val affected = drafts.filter { line ->
        val previous = book.linesById[line.id]
        previous != null && line.price.toLongOrNull() != previous.price
    }.flatMap { book.entriesByLine[it.id].orEmpty() }

    fun update(new: LineDraft) {
        drafts = drafts.map { if (it.id == new.id) new else it }
        problem = ""
    }

    fun discard() {
        images.filterNot { it in originalPhotos }.forEach { store.photo(it).delete() }
        onBack()
    }

    fun requestBack() {
        if (busy || copyingImage) return
        if (changed) discarding = true else onBack()
    }

    fun save(allowPriceChange: Boolean = false) {
        val invalid = drafts.indexOfFirst { line ->
            val plannedValue = line.planned.toIntOrNull()
            val priceValue = line.price.toLongOrNull()
            val priceBad = if (client) (line.price.isNotBlank() && (priceValue == null || priceValue < 0L))
            else (priceValue == null || priceValue < 0L)
            line.kind.isBlank() || plannedValue == null || plannedValue <= 0 || priceBad
        }
        if (invalid >= 0) {
            problem = if (client) "Dòng ${invalid + 1} cần tên hàng, số cần làm lớn hơn 0 và đơn giá hợp lệ."
            else "Dòng ${invalid + 1} cần tên hàng, số cần làm lớn hơn 0 và đơn giá hợp lệ."
            return
        }
        val belowDone = drafts.withIndex().firstOrNull { (_, line) ->
            line.id > 0L && (line.planned.toIntOrNull() ?: 0) < book.done(line.id)
        }
        if (belowDone != null) {
            val doneCount = book.done(belowDone.value.id)
            problem = "Dòng ${belowDone.index + 1}: số cần làm không được nhỏ hơn số đã may (${number(doneCount)} món)."
            return
        }
        if (id != 0L) {
            val lineIds = book.linesByReceipt[id].orEmpty().mapTo(hashSetOf(), ReceiptLine::id)
            if (lineIds.any { lineId -> book.entriesByLine[lineId].orEmpty().any { it.date < date } }) {
                problem = "Ngày nhận phải trước hoặc trùng ngày may đầu tiên."
                return
            }
            if (book.deliveries.any { it.lineId in lineIds && it.date < date }) {
                problem = "Ngày nhận phải trước hoặc trùng ngày trả hàng đầu tiên."
                return
            }
        }
        if (affected.isNotEmpty() && !allowPriceChange) {
            changingPrice = true
            return
        }
        changingPrice = false
        focus.clearFocus()
        onSave(date, drafts.map {
            val resolvedPrice = if (it.price.isBlank()) 0L else it.price.toLong()
            ReceiptLine(it.id.coerceAtLeast(0), id, it.kind.trim(), it.size.trim(),
                it.planned.toInt(), resolvedPrice, it.note.trim(), it.urgent, it.category.trim().ifEmpty { null })
        }, images.toList())
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val name = pendingPicture
        pendingPicture = null
        if (name != null) {
            val file = store.photo(name)
            if (ok && file.length() > 0) {
                scope.launch {
                    copyingImage = true
                    var saved = false
                    try {
                        withContext(Dispatchers.IO) { compressJpegInPlace(file, context.cacheDir) }
                        images = ArrayList(images + name)
                        saved = true
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        problem = "Không xử lý được ảnh vừa chụp."
                    } finally {
                        if (!saved) file.delete()
                        copyingImage = false
                    }
                }
            } else {
                file.delete()
            }
        }
    }
    val choosePicture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val file = store.newPhoto()
            val temp = File.createTempFile("pick-", ".img", context.cacheDir)
            copyingImage = true
            var copied = false
            try {
                withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error("Không đọc được ảnh.")
                    input.use { stream -> temp.outputStream().use { stream.copyTo(it) } }
                    check(temp.length() > 0)
                    compressImageToJpeg(temp, file)
                    check(file.length() > 0)
                }
                images = ArrayList(images + file.name)
                copied = true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                problem = "Tệp đã chọn không phải ảnh hợp lệ hoặc chưa lưu được."
            } finally {
                temp.delete()
                if (!copied) file.delete()
                copyingImage = false
            }
        }
    }
    BackHandler(onBack = ::requestBack)
    Screen(footer = {
        FormProblem(problem)
        PrimaryAction("Lưu phiếu nhận", onClick = { save() }, enabled = !busy && !copyingImage)
    }) {
        TextButton(onClick = ::requestBack, enabled = !busy) { Text("Quay lại") }
        Heading(if (id == 0L) "Thêm phiếu nhận" else "Sửa phiếu nhận")
        DateButton(date, { date = it }, "Ngày nhận", !busy)
        for ((index, draft) in drafts.withIndex()) {
            key(draft.id) {
                PaperBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hàng ${index + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        val lineUsed = draft.id > 0L && (
                            draft.id in book.entriesByLine ||
                                book.deliveries.any { it.lineId == draft.id } ||
                                book.reports.any { it.lineId == draft.id }
                            )
                        if (drafts.size > 1 && !lineUsed) {
                            TextButton(onClick = { drafts = drafts.filterNot { it.id == draft.id }; problem = "" },
                                enabled = !busy) { Text("Bỏ dòng") }
                        }
                    }
                    FormField("Tên loại hàng", draft.kind, { update(draft.copy(kind = it)) }, enabled = !busy)
                    if(draft.kind.isNotBlank()) {
                        var changeCategory by rememberSaveable { mutableStateOf(false) }
                        TextButton(onClick={changeCategory=!changeCategory}) { Text("Loại: "+draft.category.ifBlank { inferCategory(draft.kind) }+" · Sửa") }
                        if(changeCategory) FormField("Xếp vào loại",draft.category,{update(draft.copy(category=it))})
                    }
                    if (knownNames.isNotEmpty()) {
                        TextButton(onClick = { choosingName = draft.id }, enabled = !busy) { Text("Chọn tên đã dùng") }
                    }
                    FormField("Size", draft.size, { update(draft.copy(size = it)) }, enabled = !busy)
                    FormField("Số cần làm", draft.planned, { update(draft.copy(planned = it)) }, numeric = true, enabled = !busy)
                    MoneyField(
                        label = if (client) "Đơn giá (₫, không bắt buộc)" else "Đơn giá (₫)",
                        value = draft.price,
                        onValue = { update(draft.copy(price = it)) },
                        enabled = !busy,
                    )
                    FormField("Ghi chú", draft.note, { update(draft.copy(note = it)) }, multiline = true, enabled = !busy)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(draft.urgent, role = Role.Checkbox, enabled = !busy,
                                onValueChange = { update(draft.copy(urgent = it)) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = draft.urgent, onCheckedChange = null)
                        Spacer(Modifier.width(10.dp))
                        Text("Hàng gấp")
                    }
                }
            }
        }
        SecondaryAction("Thêm loại hàng hoặc size", onClick = {
            drafts = drafts + LineDraft(minOf(0L, drafts.minOf(LineDraft::id)) - 1)
        }, enabled = !busy)
        Subheading("Ảnh phiếu hoặc mẫu")
        for (name in images) {
            key(name) {
                ReceiptPicture(store.photo(name))
                TextButton(onClick = {
                    images = ArrayList(images - name)
                    if (name !in originalPhotos) store.photo(name).delete()
                }, enabled = !busy) { Text("Bỏ ảnh") }
            }
        }
        SecondaryAction("Chụp ảnh", onClick = {
            val file = store.newPhoto()
            try {
                file.createNewFile()
                pendingPicture = file.name
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
                takePicture.launch(uri)
            } catch (_: Exception) {
                pendingPicture = null
                file.delete()
                problem = "Chưa mở được máy ảnh. Bạn có thể chọn ảnh có sẵn."
            }
        }, enabled = !busy && !copyingImage && pendingPicture == null)
        TextButton(onClick = { choosePicture.launch(arrayOf("image/*")) }, enabled = !busy && !copyingImage) {
            Text(if (copyingImage) "Đang lưu ảnh…" else "Chọn ảnh có sẵn")
        }
    }

    choosingName?.let { lineId ->
        ChooseKind(knownNames, onDismiss = { choosingName = null }, onPick = { name ->
            drafts.firstOrNull { it.id == lineId }?.let { update(it.copy(kind = name)) }
            choosingName = null
        })
    }
    if (discarding) Confirm("Bỏ phiếu đang sửa?", "Các thay đổi trên màn hình này chưa được lưu.", "Bỏ thay đổi",
        onConfirm = { discarding = false; discard() }, onCancel = { discarding = false })
    if (changingPrice && affected.isNotEmpty()) {
        val months = affected.map { java.time.YearMonth.from(LocalDate.ofEpochDay(it.date)) }.distinct().sorted()
        val dates = months.take(5).joinToString(", ") { "${it.monthValue}/${it.year}" }
        val more = if (months.size > 5) " và ${months.size - 5} tháng khác" else ""
        Confirm("Cập nhật đơn giá?",
            "Đơn giá mới sẽ tính lại ${number(affected.size)} ghi chép trong tháng $dates$more.",
            "Lưu đơn giá",
            onConfirm = { save(allowPriceChange = true) }, onCancel = { changingPrice = false })
    }
}

@Composable
private fun ChooseKind(names: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.medium, color = Paper) {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Subheading("Tên hàng đã dùng")
                if (names.size > 5) FormField("Tìm tên hàng", query, { query = it })
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(names.filter { it.contains(query.trim(), ignoreCase = true) }) { name ->
                        HorizontalDivider(color = Rule)
                        Box(Modifier.fillMaxWidth().clickable { onPick(name) }.heightIn(min = 48.dp)
                            .padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                            Text(name)
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Đóng") }
            }
        }
    }
}

@Composable
private fun ReceiptPicture(file: File) {
    var viewing by rememberSaveable { mutableStateOf(false) }
    val preview by pictureBitmap(file, 640)
    val image = preview
    if (image != null) {
        Surface(shape = MaterialTheme.shapes.small, color = SurfaceWhite, modifier = Modifier.fillMaxWidth()) {
            Image(image, contentDescription = "Xem ảnh đã lưu",
                modifier = Modifier.fillMaxWidth().heightIn(min = 92.dp, max = 210.dp).clickable { viewing = true },
                contentScale = ContentScale.Fit)
        }
    } else {
        Hint("Ảnh đính kèm")
    }
    if (viewing) Dialog(onDismissRequest = { viewing = false }) {
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val full by pictureBitmap(file, 1600)
                (full ?: image)?.let {
                    Image(it, contentDescription = "Ảnh phiếu hoặc mẫu", modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp),
                        contentScale = ContentScale.Fit)
                }
                TextButton(onClick = { viewing = false }) { Text("Đóng") }
            }
        }
    }
}

@Composable
private fun pictureBitmap(file: File, maxSize: Int) = produceState<ImageBitmap?>(null, file, maxSize) {
    value = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSize) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@withContext null
        val transform = exifMatrix(file) ?: return@withContext bitmap.asImageBitmap()
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true).also {
            if (it !== bitmap) bitmap.recycle()
        }.asImageBitmap()
    }
}

private fun exifMatrix(file: File): Matrix? {
    val orientation = runCatching { ExifInterface(file) }.getOrNull() ?: return null
    val rotation = orientation.rotationDegrees
    val flipped = orientation.isFlipped
    if (!flipped && rotation == 0) return null
    return Matrix().apply {
        if (flipped) postScale(-1f, 1f)
        if (rotation != 0) postRotate(rotation.toFloat())
    }
}

private const val MAX_STORED_IMAGE_PX = 1600
private const val STORED_JPEG_QUALITY = 82

private fun compressJpegInPlace(file: File, cacheDir: File) {
    val compressed = File.createTempFile("norm-", ".jpg", cacheDir)
    try {
        compressImageToJpeg(file, compressed)
        compressed.inputStream().use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    } finally {
        compressed.delete()
    }
}

private fun compressImageToJpeg(source: File, target: File) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(source.path, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Ảnh không đọc được." }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_STORED_IMAGE_PX * 2) sample *= 2
    val decoded = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: error("Không giải mã được ảnh.")
    val matrix = exifMatrix(source)
    val oriented = if (matrix == null) {
        decoded
    } else {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
            if (it !== decoded) decoded.recycle()
        }
    }
    val longest = maxOf(oriented.width, oriented.height)
    val finalBitmap = if (longest > MAX_STORED_IMAGE_PX) {
        val scale = MAX_STORED_IMAGE_PX.toFloat() / longest
        val w = (oriented.width * scale).toInt().coerceAtLeast(1)
        val h = (oriented.height * scale).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(oriented, w, h, true).also {
            if (it !== oriented) oriented.recycle()
        }
    } else {
        oriented
    }
    try {
        target.outputStream().buffered().use { out ->
            check(finalBitmap.compress(Bitmap.CompressFormat.JPEG, STORED_JPEG_QUALITY, out))
        }
    } finally {
        finalBitmap.recycle()
    }
}
