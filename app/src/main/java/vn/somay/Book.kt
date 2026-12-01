package vn.somay

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigInteger
import java.text.NumberFormat
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

@Entity(tableName = "receipts")
data class Receipt(@PrimaryKey(autoGenerate = true) val id: Long = 0, val date: Long, @androidx.room.ColumnInfo(defaultValue = "0") val client: Boolean = false, val created: Long? = null, val edited: Long? = null)

@Entity(
    tableName = "receipt_lines",
    foreignKeys = [ForeignKey(entity = Receipt::class, parentColumns = ["id"], childColumns = ["receiptId"])],
    indices = [Index("receiptId")],
)
data class ReceiptLine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val receiptId: Long = 0,
    val kind: String,
    val size: String,
    val planned: Int,
    val price: Long,
    val note: String,
    val urgent: Boolean,
    val categoryName: String? = null,
)

@Entity(
    tableName = "work_entries",
    primaryKeys = ["lineId", "date"],
    foreignKeys = [ForeignKey(entity = ReceiptLine::class, parentColumns = ["id"], childColumns = ["lineId"])],
    indices = [Index("date")],
)
data class WorkEntry(val lineId: Long, val date: Long, val quantity: Int, val note: String)

@Entity(
    tableName = "receipt_photos",
    foreignKeys = [ForeignKey(entity = Receipt::class, parentColumns = ["id"], childColumns = ["receiptId"])],
    indices = [Index("receiptId")],
)
data class ReceiptPhoto(@PrimaryKey val filename: String, val receiptId: Long)

@Entity(tableName = "deliveries", indices = [Index("lineId")], foreignKeys = [ForeignKey(entity = ReceiptLine::class, parentColumns = ["id"], childColumns = ["lineId"])])
data class Delivery(@PrimaryKey(autoGenerate = true) val id: Long = 0, val lineId: Long, val date: Long, val qty: Int, val fee: Long? = null)

@Entity(tableName = "reports", primaryKeys = ["lineId","month","person"], foreignKeys = [ForeignKey(entity = ReceiptLine::class, parentColumns = ["id"], childColumns = ["lineId"])])
data class Report(val lineId: Long, val month: String, val person: String, val qty: Int)

data class Book(
    val receipts: List<Receipt> = emptyList(),
    val lines: List<ReceiptLine> = emptyList(),
    val entries: List<WorkEntry> = emptyList(),
    val photos: List<ReceiptPhoto> = emptyList(),
    val deliveries: List<Delivery> = emptyList(),
    val reports: List<Report> = emptyList(),
) {
    val receiptsById = receipts.associateBy(Receipt::id)
    val linesById = lines.associateBy(ReceiptLine::id)
    val linesByReceipt = lines.groupBy(ReceiptLine::receiptId)
    val entriesByLine = entries.groupBy(WorkEntry::lineId)
    val entriesByDate = entries.groupBy(WorkEntry::date)
    val photosByReceipt = photos.groupBy(ReceiptPhoto::receiptId)

    fun done(lineId: Long) = entriesByLine[lineId].orEmpty().sumOf { it.quantity.toLong() }

    fun month(month: YearMonth): List<MonthLine> {
        val first = month.atDay(1).toEpochDay()
        val last = month.atEndOfMonth().toEpochDay()
        val work = entries.filter { it.date in first..last }.map { entry ->
            MonthWork(entry, linesById.getValue(entry.lineId))
        }
        return work.groupBy { it.line.key }.map { (key, workItems) ->
            val ordered = workItems.sortedWith(compareBy({ it.entry.date }, { it.line.receiptId }, { it.line.id }))
            MonthLine(key, ordered.first().line.kind, ordered.first().line.size, ordered)
        }.sortedWith(compareBy(java.text.Collator.getInstance(VIETNAMESE), MonthLine::kind).thenBy { it.size })
    }

    fun monthSummary(month: YearMonth, client: Boolean): MonthSummary {
        val rows = month(month)
        val first = month.atDay(1).toEpochDay()
        val last = month.atEndOfMonth().toEpochDay()
        val returns = deliveries.filter { it.date in first..last }
        val totalQty = rows.sumOf { it.quantity }
        if (!client) {
            val unpriced = rows.sumOf { row ->
                row.work.filter { it.line.price <= 0L }.sumOf { it.entry.quantity.toLong() }
            }
            return MonthSummary(
                totalQuantity = totalQty,
                totalAmount = rows.sumOf { it.amount },
                deliveredFee = BigInteger.ZERO,
                estimatedFee = BigInteger.ZERO,
                pendingFeeCount = 0,
                unpricedQuantity = unpriced,
            )
        }
        val feeByKey = returns.groupBy { linesById.getValue(it.lineId).key }
            .mapValues { (_, list) -> list.sumOf { (it.fee ?: 0L).toBigInteger() } }
        val deliveredFee = returns.sumOf { (it.fee ?: 0L).toBigInteger() }
        var estimatedFee = BigInteger.ZERO
        var unpriced = 0L
        for (row in rows) {
            val slipFee = feeByKey[row.key] ?: BigInteger.ZERO
            if (slipFee == BigInteger.ZERO) {
                if (row.amount > BigInteger.ZERO) {
                    estimatedFee += row.amount
                } else {
                    unpriced += row.quantity
                }
            }
        }
        return MonthSummary(
            totalQuantity = totalQty,
            totalAmount = deliveredFee + estimatedFee,
            deliveredFee = deliveredFee,
            estimatedFee = estimatedFee,
            pendingFeeCount = returns.count { it.fee == null },
            unpricedQuantity = unpriced,
        )
    }
}

data class MonthSummary(
    val totalQuantity: Long,
    val totalAmount: BigInteger,
    val deliveredFee: BigInteger,
    val estimatedFee: BigInteger,
    val pendingFeeCount: Int,
    val unpricedQuantity: Long,
)

data class ItemKey(val kind: String, val size: String)
val ReceiptLine.key: ItemKey get() = ItemKey(kind.normalized(), size.normalized())

private val spaces = Regex("\\s+")

internal fun cleanName(text: String): String =
    Normalizer.normalize(text.trim().replace(spaces, " "), Normalizer.Form.NFC)

private fun String.normalized() = cleanName(this).lowercase(Locale.ROOT)

data class MonthWork(val entry: WorkEntry, val line: ReceiptLine) {
    val amount: BigInteger get() = line.price.toBigInteger() * entry.quantity.toBigInteger()
}

data class MonthLine(val key: ItemKey, val kind: String, val size: String, val work: List<MonthWork>) {
    val quantity = work.sumOf { it.entry.quantity.toLong() }
    val amount = work.sumOf { it.amount }
    val prices = work.groupBy { it.line.price }.toSortedMap()
}

val VIETNAMESE: Locale = Locale.forLanguageTag("vi-VN")
fun number(value: Number): String = NumberFormat.getIntegerInstance(VIETNAMESE).format(value)
fun money(value: Number): String = "${number(value)}\u00a0₫"

fun shortDate(day: Long): String {
    val date = LocalDate.ofEpochDay(day)
    return "${date.dayOfMonth}/${date.monthValue}"
}

fun fullDate(day: Long): String {
    val date = LocalDate.ofEpochDay(day)
    return "${date.dayOfMonth}/${date.monthValue}/${date.year}"
}

fun monthCsv(rows: List<MonthLine>): String = buildString {
    append("\uFEFFLoại hàng,Size,Số lượng đã may,Đơn giá (VND),Thành tiền (VND)\r\n")
    for (row in rows) {
        val price = row.prices.keys.singleOrNull()?.toString() ?: "${row.prices.size} mức giá"
        append("${csvText(row.kind)},${csvText(row.size)},${row.quantity},${csvText(price)},${row.amount}\r\n")
    }
    append("Tổng tháng,,${rows.sumOf { it.quantity }},,${rows.sumOf { it.amount }}\r\n")
}

internal fun csvText(text: String): String {
    val value = if (text.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$text" else text
    return "\"${value.replace("\"", "\"\"")}\""
}
