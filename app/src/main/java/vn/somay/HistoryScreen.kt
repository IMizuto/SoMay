package vn.somay

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.YearMonth

private data class HistoryRow(
    val key: String, val group: String, val day: Long, val title: String, val detail: String,
    val receipt: Long, val work: WorkEntry? = null, val delivery: Delivery? = null, val report: Report? = null,
)

private fun Book.history(month: YearMonth): List<HistoryRow> {
    val span = month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()
    fun itemName(id: Long): String = linesById.getValue(id).let { it.kind+" · "+sizeLabel(it.size) }
    return buildList {
        receipts.filter { it.date in span }.forEach { r ->
            val lines = linesByReceipt[r.id].orEmpty()
            add(HistoryRow("p${r.id}", "Nhận hàng", r.date, "Phiếu nhận ${r.id}",
                lines.joinToString { it.kind+" · "+sizeLabel(it.size)+" × "+it.planned }, r.id))
        }
        entries.filter { it.date in span }.forEach { w ->
            add(HistoryRow("w${w.lineId}/${w.date}", "Ghi may", w.date, itemName(w.lineId),
                "Mẹ may ${w.quantity} món"+if(w.note.isBlank()) "" else " · "+w.note, linesById.getValue(w.lineId).receiptId, work=w))
        }
        deliveries.filter { it.date in span }.forEach { d ->
            val receipt = linesById.getValue(d.lineId).receiptId
            val fee = if(receiptsById.getValue(receipt).client) d.fee?.let { " · "+money(it) } ?: " · Chờ ghi tiền" else ""
            add(HistoryRow("d${d.id}", "Trả hàng", d.date, itemName(d.lineId), "Đã trả ${d.qty} món"+fee,receipt, delivery=d))
        }
        reports.filter { it.month==month.toString() }.forEach { r ->
            add(HistoryRow("r${r.lineId}/${r.month}/${r.person}", "Đối soát",span.last,itemName(r.lineId),
                r.person+" báo ${r.qty} món",linesById.getValue(r.lineId).receiptId, report=r))
        }
    }.sortedByDescending { it.day }
}

@Composable
fun HistoryScreen(
    book: Book,
    month: YearMonth,
    model: BookViewModel,
    onReceipt: (Long) -> Unit,
    onEdit: (String) -> Unit,
) {
    val rows = remember(book, month) { book.history(month) }
    var filter by rememberSaveable { mutableStateOf("Tất cả") }
    var deleting by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading("Lịch sử")
            val choices = listOf("Tất cả", "Nhận hàng", "Ghi may", "Trả hàng", "Đối soát")
            Picker("Loại ghi chép", choices.map { it to it }, filter) { filter = it }
        }
        val visible = rows.filter { filter == "Tất cả" || it.group == filter }
        if (visible.isEmpty()) item { Hint("Chưa có ghi chép trong mục này của tháng đã chọn.") }
        items(visible, key = { it.key }) { row ->
            PaperBox {
                Hint(row.group + " · " + if (row.report != null) "Tháng " + month.monthValue + "/" + month.year else fullDate(row.day))
                Subheading(row.title)
                Text(row.detail)
                if (row.group == "Nhận hàng") SecondaryAction("Mở phiếu nhận", { onReceipt(row.receipt) })
                else {
                    Hint("Phiếu nhận " + row.receipt)
                    Row {
                        TextButton(onClick = { onEdit(row.key) }) { Text("Sửa") }
                        TextButton(onClick = { deleting = row.key }) { Text("Xóa", color = UrgentInk) }
                    }
                }
            }
        }
    }
    rows.find { it.key == deleting }?.let { row ->
        Confirm(
            "Xóa mục " + row.group.lowercase(VIETNAMESE) + "?",
            row.title + " · " + row.detail + ". Tổng số sẽ được tính lại.",
            "Xóa mục",
            onConfirm = {
                model.task("Chưa xóa được mục.", "Đã xóa mục.", { deleting = "" }) {
                    row.work?.let { model.store.correctWork(it, null) }
                    row.delivery?.let { model.store.correctDelivery(it, null) }
                    row.report?.let { model.store.correctReport(it, null) }
                }
            },
            onCancel = { deleting = "" },
            enabled = !model.busy,
        )
    }
}

@Composable
fun HistoryEditScreen(
    book: Book,
    rowKey: String,
    month: YearMonth,
    client: Boolean,
    model: BookViewModel,
    onBack: () -> Unit,
) {
    val rows = remember(book, month) { book.history(month) }
    val row = rows.find { it.key == rowKey }
    if (row == null) {
        Screen {
            Heading("Sửa ghi chép")
            Hint("Mục này không còn trong sổ hoặc đã thay đổi.")
            SecondaryAction("Quay lại", onBack, !model.busy)
        }
        return
    }
    val work = row.work
    val delivery = row.delivery
    val report = row.report
    var date by rememberSaveable(row.key) { mutableLongStateOf(row.day) }
    var qty by rememberSaveable(row.key) { mutableStateOf((work?.quantity ?: delivery?.qty ?: report!!.qty).toString()) }
    var note by rememberSaveable(row.key) { mutableStateOf(work?.note.orEmpty()) }
    var person by rememberSaveable(row.key) { mutableStateOf(report?.person.orEmpty()) }
    var fee by rememberSaveable(row.key) { mutableStateOf(delivery?.fee?.toString().orEmpty()) }
    var problem by rememberSaveable(row.key) { mutableStateOf("") }
    val receiptDate = book.receiptsById[row.receipt]?.date ?: 0L
    Screen(footer = {
        FormProblem(problem)
        PrimaryAction("Lưu thay đổi", {
            val n = qty.toIntOrNull()
            if (n == null || n < 0 || (report == null && n <= 0)) {
                problem = if (report == null) "Nhập số lượng lớn hơn 0." else "Số lượng báo cáo không hợp lệ."
                return@PrimaryAction
            }
            if (report == null && date < receiptDate) {
                problem = "Ngày phải từ ngày nhận hàng (${fullDate(receiptDate)})."
                return@PrimaryAction
            }
            if (report != null && cleanName(person).isBlank()) {
                problem = "Nhập tên người báo."
                return@PrimaryAction
            }
            if (delivery != null && client && fee.isNotBlank() && (fee.toLongOrNull() ?: -1L) < 0L) {
                problem = "Tiền công lần trả không hợp lệ."
                return@PrimaryAction
            }
            model.task("Chưa sửa được mục.", "Đã lưu thay đổi.", onBack) {
                work?.let { model.store.correctWork(it, it.copy(date = date, quantity = n, note = note.trim())) }
                delivery?.let { model.store.correctDelivery(it, it.copy(date = date, qty = n, fee = fee.toLongOrNull())) }
                report?.let { model.store.correctReport(it, it.copy(person = cleanName(person), qty = n)) }
            }
        }, !model.busy)
        SecondaryAction("Hủy chỉnh sửa", onBack, !model.busy)
    }) {
        Heading("Sửa " + row.group.lowercase(VIETNAMESE))
        Subheading(row.title)
        Hint("Phiếu nhận " + row.receipt)
        if (report == null) {
            DateButton(date, { date = it; problem = "" }, "Ngày", !model.busy)
        } else {
            Hint("Tháng " + report.month)
            FormField("Tên người báo", person, { person = it; problem = "" }, enabled = !model.busy)
        }
        FormField("Số lượng", qty, { qty = it; problem = "" }, numeric = true, enabled = !model.busy)
        if (work != null) FormField("Ghi chú", note, { note = it; problem = "" }, enabled = !model.busy)
        if (delivery != null && client) FormField("Tiền công lần trả (₫)", fee, { fee = it; problem = "" }, numeric = true, enabled = !model.busy)
    }
}

