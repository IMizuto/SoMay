package vn.somay

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class PendingBackup(val archive: File, val book: Book)

class Backup(private val context: Context, private val store: BookStore) {
    suspend fun write(uri: Uri) {
        val book = store.snapshot()
        require(book.photos.all { store.photo(it.filename).isFile }) { "Sổ đang thiếu ảnh để sao lưu." }
        val output = context.contentResolver.openOutputStream(uri) ?: error("Không mở được tệp sao lưu.")
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("so-may.json"))
            zip.write(book.toJson().toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for (photo in book.photos) {
                zip.putNextEntry(ZipEntry("photos/${photo.filename}"))
                store.photo(photo.filename).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun preview(uri: Uri): PendingBackup {
        context.cacheDir.listFiles { file -> file.name.startsWith("so-may-") && file.name.endsWith(".zip") }
            ?.forEach(File::delete)
        val temporary = File.createTempFile("so-may-", ".zip", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Không mở được bản sao.")
            input.use { source -> temporary.outputStream().use { source.copyLimited(it, MAX_ARCHIVE_BYTES) } }
            ZipFile(temporary).use { zip ->
                val data = zip.getEntry("so-may.json") ?: error("Tệp này không phải bản sao của Sổ May.")
                val bytes = java.io.ByteArrayOutputStream()
                zip.copyVerified(data, bytes, MAX_JSON_BYTES)
                val book = JSONObject(bytes.toString(Charsets.UTF_8.name())).toBook()
                val expected = (book.photos.map { "photos/${it.filename}" } + "so-may.json").toSet()
                val actual = zip.entries().toList()
                require(actual.size == expected.size && actual.all { !it.isDirectory && it.name in expected }) {
                    "Bản sao thiếu ảnh hoặc có tệp không hợp lệ."
                }
                return PendingBackup(temporary, book)
            }
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        }
    }

    suspend fun restore(pending: PendingBackup) {
        val created = mutableListOf<File>()
        var committed = false
        try {
            val photos = ZipFile(pending.archive).use { zip ->
                var remaining = MAX_ARCHIVE_BYTES
                pending.book.photos.map { photo ->
                    currentCoroutineContext().ensureActive()
                    val target = store.newPhoto()
                    created.add(target)
                    val source = zip.getEntry("photos/${photo.filename}") ?: error("Không tìm được ảnh trong bản sao.")
                    target.outputStream().use { remaining -= zip.copyVerified(source, it, remaining) }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(target.path, bounds)
                    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Bản sao có ảnh không đọc được." }
                    photo.copy(filename = target.name)
                }
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                val oldPhotos = store.replace(pending.book.copy(photos = photos))
                committed = true
                oldPhotos.forEach { store.photo(it.filename).delete() }
                pending.archive.delete()
            }
        } catch (failure: Exception) {
            if (!committed) created.forEach(File::delete)
            throw failure
        }
    }
}

private const val MAX_ARCHIVE_BYTES = 1024L * 1024 * 1024
private const val MAX_JSON_BYTES = 64L * 1024 * 1024
private val photoName = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.jpg")

private fun ZipFile.copyVerified(entry: ZipEntry, output: OutputStream, limit: Long): Long {
    val checksum = CRC32()
    val bytes = CheckedInputStream(getInputStream(entry), checksum).use { it.copyLimited(output, limit) }
    require(bytes == entry.size && checksum.value == entry.crc) { "Bản sao có dữ liệu bị hỏng." }
    return bytes
}

private fun InputStream.copyLimited(output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var copied = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) return copied
        copied += count
        require(copied <= limit) { "Tệp sao lưu quá lớn." }
        output.write(buffer, 0, count)
    }
}

private fun Book.toJson() = obj(
    "version" to 2,
    "receipts" to JSONArray(receipts.map { obj("id" to it.id, "date" to it.date,"client" to it.client,"created" to (it.created ?: 0L),"edited" to (it.edited ?: 0L)) }),
    "lines" to JSONArray(lines.map {
        obj("id" to it.id, "receipt" to it.receiptId, "kind" to it.kind, "size" to it.size,
            "planned" to it.planned, "price" to it.price, "note" to it.note, "urgent" to it.urgent, "category" to it.categoryName.orEmpty())
    }),
    "entries" to JSONArray(entries.map {
        obj("line" to it.lineId, "date" to it.date, "quantity" to it.quantity, "note" to it.note)
    }),
    "deliveries" to JSONArray(deliveries.map { obj("id" to it.id,"line" to it.lineId,"date" to it.date,"qty" to it.qty,"fee" to (it.fee ?: -1L)) }),
    "reports" to JSONArray(reports.map { obj("line" to it.lineId,"month" to it.month,"person" to it.person,"qty" to it.qty) }),
    "photos" to JSONArray(photos.map { obj("filename" to it.filename, "receipt" to it.receiptId) }),
)

private fun JSONObject.toBook(): Book {
    require(getInt("version") in 1..2) { "Phiên bản bản sao chưa được hỗ trợ." }
    val receipts = rows("receipts") { Receipt(getLong("id"), day("date"),optBoolean("client"),optLong("created").takeIf { it > 0 },optLong("edited").takeIf { it > 0 }) }
    val receiptDates = receipts.associate { it.id to it.date }
    require(receiptDates.size == receipts.size && receipts.all { it.id > 0 }) { "Phiếu nhận bị trùng hoặc bị lỗi." }
    val lines = rows("lines") {
        ReceiptLine(getLong("id"), getLong("receipt"), getString("kind"), getString("size"),
            getInt("planned"), getLong("price"), getString("note"), getBoolean("urgent"), optString("category").ifBlank { null })
    }
    val linesById = lines.associateBy(ReceiptLine::id)
    require(linesById.size == lines.size && lines.all {
        it.id > 0 && it.receiptId in receiptDates && it.kind.isNotBlank() && it.planned > 0 && it.price >= 0
    } && lines.map { it.receiptId }.toSet() == receiptDates.keys) { "Có dòng hàng không hợp lệ." }
    val entries = rows("entries") {
        WorkEntry(getLong("line"), day("date"), getInt("quantity"), getString("note"))
    }
    require(entries.distinctBy { it.lineId to it.date }.size == entries.size && entries.all { entry ->
        val line = linesById[entry.lineId]
        line != null && entry.date >= receiptDates.getValue(line.receiptId) && entry.quantity > 0
    }) { "Có ghi chép may không hợp lệ." }
    val photos = rows("photos") { ReceiptPhoto(getString("filename"), getLong("receipt")) }
    require(photos.distinctBy(ReceiptPhoto::filename).size == photos.size && photos.all {
        it.receiptId in receiptDates && photoName.matches(it.filename)
    }) { "Có thông tin ảnh không hợp lệ." }
    val deliveries = if (getInt("version") == 1) emptyList() else rows("deliveries") {
        Delivery(getLong("id"), getLong("line"), day("date"), getInt("qty"), getLong("fee").takeIf { it >= 0 })
    }
    require(deliveries.distinctBy(Delivery::id).size == deliveries.size && deliveries.all {
        it.id > 0 && it.lineId in linesById && it.qty > 0 && (it.fee == null || it.fee >= 0L) &&
            it.date >= receiptDates.getValue(linesById.getValue(it.lineId).receiptId)
    }) { "Có phiếu trả hàng không hợp lệ trong bản sao." }
    val receiptClients = receipts.associate { it.id to it.client }
    fun groupKey(lineId: Long): Pair<Boolean, ItemKey> {
        val line = linesById.getValue(lineId)
        return receiptClients.getValue(line.receiptId) to line.key
    }
    val entriesByGroup = entries.groupBy { groupKey(it.lineId) }
    require(deliveries.groupBy { groupKey(it.lineId) }.all { (group, list) ->
        val groupEntries = entriesByGroup[group].orEmpty()
        list.all { d ->
            list.filter { it.date <= d.date }.sumOf { it.qty.toLong() } <=
                groupEntries.filter { it.date <= d.date }.sumOf { it.quantity.toLong() }
        }
    }) { "Có lần trả hàng vượt số đã may trong bản sao." }
    val reports = if (getInt("version") == 1) emptyList() else rows("reports") {
        Report(getLong("line"), java.time.YearMonth.parse(getString("month")).toString(), cleanName(getString("person")), getInt("qty"))
    }
    require(reports.all { it.lineId in linesById && it.person.isNotBlank() && it.qty >= 0 }) {
        "Có báo cáo đối soát không hợp lệ trong bản sao."
    }
    require(reports.distinctBy { Triple(it.lineId, it.month, it.person.lowercase(VIETNAMESE)) }.size == reports.size) {
        "Có báo cáo đối soát bị trùng trong bản sao."
    }
    return Book(receipts, lines, entries, photos, deliveries, reports)
}

private fun obj(vararg values: Pair<String, Any>) = JSONObject().apply {
    for ((key, value) in values) put(key, value)
}

private fun <T> JSONObject.rows(name: String, read: JSONObject.() -> T): List<T> {
    val array = getJSONArray(name)
    return List(array.length()) { array.getJSONObject(it).read() }
}

private fun JSONObject.day(name: String): Long = LocalDate.ofEpochDay(getLong(name)).toEpochDay()
