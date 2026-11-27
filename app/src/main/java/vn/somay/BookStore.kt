package vn.somay

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.map

@Dao
interface BookDao {
    @Query("SELECT * FROM deliveries ORDER BY id") suspend fun deliveries(): List<Delivery>
    @Query("SELECT * FROM reports ORDER BY person") suspend fun reports(): List<Report>
    @androidx.room.Delete suspend fun removeDelivery(row: Delivery)
    @androidx.room.Delete suspend fun removeReport(row: Report)
    @Upsert suspend fun delivery(row: Delivery)
    @Upsert suspend fun report(row: Report)
    @Query("DELETE FROM deliveries") suspend fun clearDeliveries()
    @Query("DELETE FROM reports") suspend fun clearReports()
    @Query("SELECT * FROM receipts ORDER BY date DESC, id DESC")
    suspend fun receipts(): List<Receipt>

    @Query("SELECT * FROM receipt_lines ORDER BY id")
    suspend fun lines(): List<ReceiptLine>

    @Query("SELECT * FROM work_entries ORDER BY date DESC, lineId")
    suspend fun entries(): List<WorkEntry>

    @Query("SELECT * FROM receipt_photos ORDER BY filename")
    suspend fun photos(): List<ReceiptPhoto>

    @Insert suspend fun insertReceipt(row: Receipt): Long
    @Insert suspend fun insertReceipts(rows: List<Receipt>)
    @Insert suspend fun insertLines(rows: List<ReceiptLine>)
    @Upsert suspend fun upsertReceipt(row: Receipt)
    @Upsert suspend fun upsertLine(row: ReceiptLine)
    @Upsert suspend fun upsertWork(rows: List<WorkEntry>)
    @Insert suspend fun insertPhotos(rows: List<ReceiptPhoto>)

    @Query("DELETE FROM receipt_photos WHERE receiptId = :receiptId")
    suspend fun clearReceiptPhotos(receiptId: Long)

    @Query("DELETE FROM receipt_lines WHERE id = :lineId")
    suspend fun deleteLine(lineId: Long)

    @Query("DELETE FROM receipts WHERE id = :receiptId")
    suspend fun deleteReceipt(receiptId: Long)

    @Query("DELETE FROM work_entries WHERE lineId = :lineId AND date = :date")
    suspend fun deleteWork(lineId: Long, date: Long)

    @Query("DELETE FROM work_entries") suspend fun clearWork()
    @Query("DELETE FROM receipt_photos") suspend fun clearPhotos()
    @Query("DELETE FROM receipt_lines") suspend fun clearLines()
    @Query("DELETE FROM receipts") suspend fun clearReceipts()
}

@Database(
    entities = [Receipt::class, ReceiptLine::class, WorkEntry::class, ReceiptPhoto::class, Delivery::class, Report::class],
    version = 2,
    autoMigrations = [androidx.room.AutoMigration(from = 1, to = 2)],
    exportSchema = true,
)
abstract class BookDatabase : RoomDatabase() {
    abstract fun book(): BookDao
}

class BookStore(context: Context) {
    private val db = Room.databaseBuilder(context, BookDatabase::class.java, "so-may.db").build()
    private val dao = db.book()
    val photoDirectory = File(context.filesDir, "photos").apply { mkdirs() }

    val changes = db.invalidationTracker
        .createFlow("receipts", "receipt_lines", "work_entries", "receipt_photos", "deliveries", "reports")
        .map { snapshot() }

    suspend fun snapshot(): Book = db.withTransaction {
        Book(dao.receipts(), dao.lines(), dao.entries(), dao.photos(), dao.deliveries(), dao.reports())
    }

    fun newPhoto(): File = File(photoDirectory, "${UUID.randomUUID()}.jpg")
    fun photo(name: String): File = File(photoDirectory, name)

    suspend fun saveReceipt(id: Long, date: Long, lines: List<ReceiptLine>, photos: List<String>, client: Boolean = false) {
        val oldPhotos = db.withTransaction {
            val existing = snapshot()
            val existingReceipt = if (id == 0L) null else existing.receiptsById[id]
                ?: throw IllegalArgumentException("Phiếu nhận này đã được thay đổi.")
            val actualClient = existingReceipt?.client ?: client
            val previousLines = existing.linesByReceipt[id].orEmpty()
            val previousIds = previousLines.mapTo(hashSetOf(), ReceiptLine::id)
            val usedLineIds = existing.entriesByLine.keys
            val usedDeliveries = existing.deliveries.mapTo(hashSetOf(), Delivery::lineId)
            val usedReports = existing.reports.mapTo(hashSetOf(), Report::lineId)
            val removed = previousLines.filter { old -> lines.none { it.id == old.id } }
            require(lines.isNotEmpty()) { "Thêm ít nhất một dòng hàng." }
            require(lines.all { it.id == 0L || it.id in previousIds }) { "Có dòng hàng không thuộc phiếu này." }
            require(lines.all { it.kind.isNotBlank() && it.planned > 0 && it.price >= 0 }) { "Thông tin dòng hàng không hợp lệ." }
            require(removed.none { it.id in usedLineIds }) { "Dòng hàng đã có ghi chép may." }
            require(removed.none { it.id in usedDeliveries }) { "Dòng hàng đã có phiếu trả hàng." }
            require(removed.none { it.id in usedReports }) { "Dòng hàng đã có báo cáo đối soát." }
            require(lines.all { it.id == 0L || existing.done(it.id) <= it.planned }) {
                "Số cần làm không được nhỏ hơn số đã may."
            }
            require(previousLines.none { line ->
                existing.entriesByLine[line.id].orEmpty().any { it.date < date }
            }) { "Ngày nhận phải trước hoặc trùng ngày may đầu tiên." }
            require(existing.deliveries.none { it.lineId in previousIds && it.date < date }) {
                "Ngày nhận phải trước hoặc trùng ngày trả hàng đầu tiên."
            }
            require(photos.distinct().size == photos.size) { "Danh sách ảnh bị trùng." }
            require(photos.all { photo(it).isFile && photo(it).length() > 0 }) { "Có ảnh chưa lưu xong." }
            val receiptId = if (id == 0L) {
                dao.insertReceipt(Receipt(date = date, client = actualClient, created = System.currentTimeMillis()))
            } else {
                dao.upsertReceipt(existingReceipt!!.copy(date = date, edited = System.currentTimeMillis()))
                id
            }
            for (line in removed) dao.deleteLine(line.id)
            for (line in lines) {
                val normalizedLine = if (actualClient) line.copy(receiptId = receiptId, price = 0L) else line.copy(receiptId = receiptId)
                dao.upsertLine(normalizedLine)
            }
            dao.clearReceiptPhotos(receiptId)
            dao.insertPhotos(photos.map { ReceiptPhoto(it, receiptId) })
            existing.photosByReceipt[receiptId].orEmpty()
        }
        oldPhotos.filter { it.filename !in photos }.forEach { photo(it.filename).delete() }
    }

    suspend fun deleteReceipt(id: Long) {
        val photos = db.withTransaction {
            val current = snapshot()
            val lines = current.linesByReceipt[id].orEmpty()
            val lineIds = lines.mapTo(hashSetOf(), ReceiptLine::id)
            require(lines.none { it.id in current.entriesByLine }) { "Phiếu này đã có ghi chép may." }
            require(current.deliveries.none { it.lineId in lineIds }) { "Phiếu này đã có phiếu trả hàng." }
            require(current.reports.none { it.lineId in lineIds }) { "Phiếu này đã có báo cáo đối soát." }
            dao.clearReceiptPhotos(id)
            for (line in lines) dao.deleteLine(line.id)
            dao.deleteReceipt(id)
            current.photosByReceipt[id].orEmpty()
        }
        photos.forEach { photo(it.filename).delete() }
    }

    private fun Book.groupLineIds(lineId: Long): Set<Long> {
        val line = linesById[lineId] ?: return setOf(lineId)
        val isClient = receiptsById[line.receiptId]?.client ?: false
        val key = line.key
        return lines.filter { other ->
            other.key == key && (receiptsById[other.receiptId]?.client ?: false) == isClient
        }.mapTo(hashSetOf(), ReceiptLine::id)
    }

    private fun checkGroupDeliveries(entries: List<WorkEntry>, deliveries: List<Delivery>) {
        require(deliveries.all { d ->
            deliveries.filter { it.date <= d.date }.sumOf { it.qty.toLong() } <=
                entries.filter { it.date <= d.date }.sumOf { it.quantity.toLong() }
        }) { "Số may phải đủ cho các lần đã trả hàng." }
    }

    suspend fun recordWork(row: WorkEntry) = db.withTransaction {
        val b = snapshot()
        val line = b.linesById[row.lineId] ?: throw IllegalArgumentException("Không tìm thấy dòng hàng.")
        val receipt = b.receiptsById[line.receiptId] ?: throw IllegalArgumentException("Không tìm thấy lần nhận hàng.")
        require(row.date >= receipt.date) { "Ngày may phải từ ngày nhận hàng (${fullDate(receipt.date)})." }
        val others = b.entriesByLine[row.lineId].orEmpty().filter { it.date != row.date }
        require(row.quantity >= 0) { "Số may không hợp lệ." }
        require(others.sumOf { it.quantity.toLong() } + row.quantity <= line.planned) { "Số may vượt số nhận (${number(line.planned)} món)." }
        val groupIds = b.groupLineIds(row.lineId)
        val groupEntries = b.entries.filter { it.lineId in groupIds && !(it.lineId == row.lineId && it.date == row.date) } +
            if (row.quantity > 0) listOf(row) else emptyList()
        val groupDeliveries = b.deliveries.filter { it.lineId in groupIds }
        checkGroupDeliveries(groupEntries, groupDeliveries)
        if (row.quantity == 0) dao.deleteWork(row.lineId, row.date) else dao.upsertWork(listOf(row))
    }

    suspend fun recordWorkForGroup(lineIds: List<Long>, date: Long, totalQty: Int, note: String) = db.withTransaction {
        val b = snapshot()
        val lines = lineIds.mapNotNull { b.linesById[it] }
            .filter { (b.receiptsById[it.receiptId]?.date ?: Long.MAX_VALUE) <= date }
            .sortedWith(compareBy({ b.receiptsById.getValue(it.receiptId).date }, { it.id }))
        require(lines.isNotEmpty()) { "Không tìm thấy mẫu hàng hợp lệ tính đến ngày này." }
        require(totalQty >= 0) { "Số may không hợp lệ." }
        val targetSet = lines.mapTo(hashSetOf(), ReceiptLine::id)
        val groupIds = b.groupLineIds(lines.first().id)
        val capacities = lines.map { line ->
            val otherDone = b.entriesByLine[line.id].orEmpty().filter { it.date != date }.sumOf { it.quantity.toLong() }
            line to (line.planned - otherDone).coerceAtLeast(0L)
        }
        val maxAssignable = capacities.sumOf { it.second }
        val totalPlanned = lines.sumOf { it.planned.toLong() }
        require(totalQty <= maxAssignable) { "Tổng số may vượt số nhận (${number(totalPlanned)} món)." }
        var remaining = totalQty
        val assigned = mutableListOf<WorkEntry>()
        for ((line, cap) in capacities) {
            val give = minOf(remaining.toLong(), cap).toInt()
            remaining -= give
            if (give > 0) assigned.add(WorkEntry(line.id, date, give, note))
        }
        val groupEntries = b.entries.filter { it.lineId in groupIds && !(it.lineId in targetSet && it.date == date) } + assigned
        val groupDeliveries = b.deliveries.filter { it.lineId in groupIds }
        checkGroupDeliveries(groupEntries, groupDeliveries)
        for (line in lines) {
            val entry = assigned.find { it.lineId == line.id }
            if (entry == null) dao.deleteWork(line.id, date) else dao.upsertWork(listOf(entry))
        }
    }

    suspend fun deliver(row: Delivery) = db.withTransaction {
        val b = snapshot()
        val line = b.linesById[row.lineId] ?: throw IllegalArgumentException("Không tìm thấy dòng hàng.")
        val receipt = b.receiptsById[line.receiptId] ?: throw IllegalArgumentException("Không tìm thấy lần nhận hàng.")
        if (row.id == 0L) {
            require(row.date >= receipt.date) { "Ngày trả phải từ ngày nhận hàng (${fullDate(receipt.date)})." }
            require(row.qty > 0) { "Số món trả phải lớn hơn 0." }
            val groupIds = b.groupLineIds(row.lineId)
            val all = b.deliveries.filter { it.lineId in groupIds } + row
            val groupEntries = b.entries.filter { it.lineId in groupIds }
            require(all.all { d ->
                all.filter { it.date <= d.date }.sumOf { it.qty.toLong() } <=
                    groupEntries.filter { it.date <= d.date }.sumOf { it.quantity.toLong() }
            }) { "Số trả vượt số đã may." }
        } else {
            require(b.deliveries.any { it.id == row.id && it.copy(fee = row.fee) == row }) { "Lần trả vừa thay đổi. Mở lại để sửa." }
            require(row.fee == null || row.fee >= 0L) { "Tiền công lần trả không hợp lệ." }
        }
        dao.delivery(row)
    }

    suspend fun deliverForGroup(lineIds: List<Long>, date: Long, qty: Int) = db.withTransaction {
        val b = snapshot()
        val lines = lineIds.mapNotNull { b.linesById[it] }
            .filter { (b.receiptsById[it.receiptId]?.date ?: Long.MAX_VALUE) <= date }
            .sortedWith(compareBy({ b.receiptsById.getValue(it.receiptId).date }, { it.id }))
        require(lines.isNotEmpty()) { "Không tìm thấy mẫu hàng hợp lệ tại ngày này." }
        require(qty > 0) { "Số món trả phải lớn hơn 0." }
        val targetLine = lines.first()
        val row = Delivery(lineId = targetLine.id, date = date, qty = qty)
        val groupIds = b.groupLineIds(targetLine.id)
        val all = b.deliveries.filter { it.lineId in groupIds } + row
        val groupEntries = b.entries.filter { it.lineId in groupIds }
        require(all.all { d ->
            all.filter { it.date <= d.date }.sumOf { it.qty.toLong() } <=
                groupEntries.filter { it.date <= d.date }.sumOf { it.quantity.toLong() }
        }) { "Số trả vượt số đã may." }
        dao.delivery(row)
    }

    suspend fun recordReport(row: Report) = db.withTransaction {
        val b = snapshot()
        val cleaned = cleanName(row.person)
        require(row.lineId in b.linesById) { "Không tìm thấy dòng hàng." }
        require(cleaned.isNotBlank()) { "Nhập tên người báo." }
        require(row.qty >= 0) { "Số lượng báo cáo không hợp lệ." }
        val existingName = b.reports.find {
            it.lineId == row.lineId && it.month == row.month && cleanName(it.person).equals(cleaned, ignoreCase = true)
        }?.person ?: cleaned
        dao.report(row.copy(person = existingName))
    }

    suspend fun recordReportForGroup(lineIds: List<Long>, month: String, person: String, qty: Int) = db.withTransaction {
        val b = snapshot()
        val lines = lineIds.mapNotNull { b.linesById[it] }
            .sortedWith(compareBy({ b.receiptsById.getValue(it.receiptId).date }, { it.id }))
        val cleaned = cleanName(person)
        require(lines.isNotEmpty()) { "Không tìm thấy mẫu hàng." }
        require(cleaned.isNotBlank()) { "Nhập tên người báo." }
        require(qty >= 0) { "Số lượng báo cáo không hợp lệ." }
        val primaryId = lines.first().id
        val groupIds = b.groupLineIds(primaryId)
        val matching = b.reports.filter {
            it.lineId in groupIds && it.month == month && cleanName(it.person).equals(cleaned, ignoreCase = true)
        }
        val existingName = matching.firstOrNull()?.person ?: cleaned
        for (old in matching) {
            if (old.lineId != primaryId || old.person != existingName) dao.removeReport(old)
        }
        dao.report(Report(primaryId, month, existingName, qty))
    }

    suspend fun correctWork(old: WorkEntry, replacement: WorkEntry?) = db.withTransaction {
        val b = snapshot()
        require(old in b.entries) { "Ghi chép vừa thay đổi. Mở lại để sửa." }
        if (replacement != null) {
            val line = b.linesById[old.lineId] ?: throw IllegalArgumentException("Không tìm thấy dòng hàng.")
            val receipt = b.receiptsById.getValue(line.receiptId)
            require(replacement.lineId == old.lineId) { "Không thể đổi dòng hàng khi sửa." }
            require(replacement.quantity > 0) { "Số lượng phải lớn hơn 0." }
            require(replacement.date >= receipt.date) { "Ngày may phải từ ngày nhận hàng." }
            require(replacement.date == old.date || b.entries.none { it.lineId == old.lineId && it.date == replacement.date }) { "Ngày này đã có ghi chép của cùng mẫu hàng." }
        }
        dao.deleteWork(old.lineId, old.date)
        recordWork(replacement ?: old.copy(quantity = 0))
    }

    suspend fun correctDelivery(old: Delivery, replacement: Delivery?) = db.withTransaction {
        require(old in dao.deliveries()) { "Lần trả vừa thay đổi. Mở lại để sửa." }
        dao.removeDelivery(old)
        if (replacement != null) {
            val b = snapshot()
            val line = b.linesById[old.lineId] ?: throw IllegalArgumentException("Không tìm thấy dòng hàng.")
            val receipt = b.receiptsById.getValue(line.receiptId)
            require(replacement.lineId == old.lineId) { "Không thể đổi dòng hàng khi sửa." }
            require(replacement.date >= receipt.date) { "Ngày trả phải từ ngày nhận hàng." }
            require(replacement.qty > 0) { "Số món trả phải lớn hơn 0." }
            require(replacement.fee == null || replacement.fee >= 0L) { "Tiền công lần trả không hợp lệ." }
            val groupIds = b.groupLineIds(old.lineId)
            val all = b.deliveries.filter { it.lineId in groupIds } + replacement
            val groupEntries = b.entries.filter { it.lineId in groupIds }
            require(all.all { d ->
                all.filter { it.date <= d.date }.sumOf { it.qty.toLong() } <=
                    groupEntries.filter { it.date <= d.date }.sumOf { it.quantity.toLong() }
            }) { "Số trả vượt số đã may tại ngày trả." }
            dao.delivery(replacement)
        }
    }

    suspend fun correctReport(old: Report, replacement: Report?) = db.withTransaction {
        val b = snapshot()
        val reports = b.reports
        require(old in reports) { "Báo cáo vừa thay đổi. Mở lại để sửa." }
        if (replacement != null) {
            val cleaned = cleanName(replacement.person)
            require(cleaned.isNotBlank()) { "Nhập tên người báo." }
            require(replacement.qty >= 0) { "Số lượng báo cáo không hợp lệ." }
            val groupIds = b.groupLineIds(old.lineId)
            require(reports.none {
                it != old && it.lineId in groupIds && it.month == replacement.month &&
                    cleanName(it.person).equals(cleaned, ignoreCase = true)
            }) { "Người này đã có báo cáo trong tháng." }
        }
        dao.removeReport(old)
        if (replacement != null) dao.report(replacement.copy(person = cleanName(replacement.person)))
    }

    suspend fun replace(book: Book) = db.withTransaction {
        val oldPhotos = dao.photos()
        dao.clearDeliveries()
        dao.clearReports()
        dao.clearWork()
        dao.clearPhotos()
        dao.clearLines()
        dao.clearReceipts()
        dao.insertReceipts(book.receipts)
        dao.insertLines(book.lines)
        dao.upsertWork(book.entries)
        dao.insertPhotos(book.photos)
        book.deliveries.forEach { dao.delivery(it) }
        book.reports.forEach { dao.report(it) }
        oldPhotos
    }
}
