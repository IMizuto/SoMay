package vn.somay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth

private data class HistoryRow(
    val key: String, val group: String, val day: Long, val title: String, val detail: String,
    val receipt: Long, val work: WorkEntry? = null, val delivery: Delivery? = null, val report: Report? = null,
)

private fun Book.history(month: YearMonth): List<HistoryRow> {
    val span = month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()
    fun itemName(id: Long): String = linesById.getValue(id).let { it.kind + " · " + sizeLabel(it.size) }
    return buildList {
        receipts.filter { it.date in span }.forEach { r ->
            val lines = linesByReceipt[r.id].orEmpty()
            add(
                HistoryRow(
                    key = "p${r.id}",
                    group = "Nhận hàng",
                    day = r.date,
                    title = lines.joinToString { "${it.kind} (${sizeLabel(it.size)}) × ${number(it.planned)}" },
                    detail = "Nhận ${fullDate(r.date)} · ${lines.size} mẫu",
                    receipt = r.id,
                ),
            )
        }
        entries.filter { it.date in span }.forEach { w ->
            add(
                HistoryRow(
                    key = "w${w.lineId}/${w.date}",
                    group = "Ghi may",
                    day = w.date,
                    title = itemName(w.lineId),
                    detail = "Đã may ${number(w.quantity)} món" + if (w.note.isBlank()) "" else " · ${w.note}",
                    receipt = linesById.getValue(w.lineId).receiptId,
                    work = w,
                ),
            )
        }
        deliveries.filter { it.date in span }.forEach { d ->
            val receipt = linesById.getValue(d.lineId).receiptId
            val fee = if (receiptsById.getValue(receipt).client) {
                d.fee?.let { " · ${money(it)}" } ?: " · Chờ ghi tiền"
            } else ""
            add(
                HistoryRow(
                    key = "d${d.id}",
                    group = "Trả hàng",
                    day = d.date,
                    title = itemName(d.lineId),
                    detail = "Đã trả ${number(d.qty)} món$fee",
                    receipt = receipt,
                    delivery = d,
                ),
            )
        }
        reports.filter { it.month == month.toString() }.forEach { r ->
            add(
                HistoryRow(
                    key = "r${r.lineId}/${r.month}/${r.person}",
                    group = "Tổng kết",
                    day = span.last,
                    title = itemName(r.lineId),
                    detail = "${r.person} báo ${number(r.qty)} món",
                    receipt = linesById.getValue(r.lineId).receiptId,
                    report = r,
                ),
            )
        }
    }.sortedWith(compareByDescending<HistoryRow> { it.day }.thenBy { it.group })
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
    val today = LocalDate.now().toEpochDay()
    val choices = listOf("Tất cả", "Nhận hàng", "Ghi may", "Trả hàng", "Tổng kết")
    val counts = remember(rows) { rows.groupingBy(HistoryRow::group).eachCount() }
    val visible = remember(rows, filter) {
        if (filter == "Tất cả") rows else rows.filter { it.group == filter }
    }
    val datedGroups = remember(visible) {
        visible.filter { it.report == null }.groupBy(HistoryRow::day).toSortedMap(reverseOrder())
    }
    val reportRows = remember(visible) { visible.filter { it.report != null } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            PaperBox(containerColor = SoftGreen, borderColor = SoftGreen) {
                Text(
                    "Hoạt động tháng ${month.monthValue}/${month.year}",
                    style = MaterialTheme.typography.titleMedium,
                    color = Green,
                )
                Text(
                    "Nhận: ${counts["Nhận hàng"] ?: 0}  ·  May: ${counts["Ghi may"] ?: 0}  ·  Trả: ${counts["Trả hàng"] ?: 0}  ·  Tổng kết: ${counts["Tổng kết"] ?: 0}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink,
                )
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Green,
                    selectedLabelColor = SurfaceWhite,
                    containerColor = SurfaceWhite,
                    labelColor = SecondaryInk,
                )
                for (choice in choices) {
                    val c = if (choice == "Tất cả") rows.size else (counts[choice] ?: 0)
                    FilterChip(
                        selected = filter == choice,
                        onClick = { filter = choice },
                        label = { Text("$choice ($c)") },
                        colors = chipColors,
                    )
                }
            }
        }

        if (visible.isEmpty()) {
            item {
                PaperBox {
                    Hint("Chưa có ghi chép trong mục này của tháng đã chọn.")
                }
            }
        }

        datedGroups.forEach { (dayKey, dayRows) ->
            item(key = "header-$dayKey") {
                val label = when (dayKey) {
                    today -> "Hôm nay · ${fullDate(dayKey)}"
                    today - 1L -> "Hôm qua · ${fullDate(dayKey)}"
                    else -> fullDate(dayKey)
                }
                DaySectionHeader(label = label, count = dayRows.size)
            }
            items(dayRows, key = { it.key }) { row ->
                HistoryItemCard(
                    row = row,
                    onReceipt = { onReceipt(row.receipt) },
                    onEdit = { onEdit(row.key) },
                    onDelete = { deleting = row.key },
                )
            }
        }

        if (reportRows.isNotEmpty()) {
            item(key = "header-reports") {
                DaySectionHeader(label = "Tổng kết tháng ${month.monthValue}/${month.year}", count = reportRows.size)
            }
            items(reportRows, key = { it.key }) { row ->
                HistoryItemCard(
                    row = row,
                    onReceipt = { onReceipt(row.receipt) },
                    onEdit = { onEdit(row.key) },
                    onDelete = { deleting = row.key },
                )
            }
        }
    }

    rows.find { it.key == deleting }?.let { row ->
        Confirm(
            "Xóa mục ${row.group.lowercase(VIETNAMESE)}?",
            "${row.title} · ${row.detail}. Tổng số sẽ được tính lại.",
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
private fun DaySectionHeader(label: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = Green,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "$count mục",
            style = MaterialTheme.typography.bodySmall,
            color = SecondaryInk,
        )
    }
}

@Composable
private fun HistoryItemCard(
    row: HistoryRow,
    onReceipt: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val (badgeBg, badgeFg) = when (row.group) {
        "Nhận hàng" -> Color(0xFFE7EFF6) to Color(0xFF204E78)
        "Ghi may" -> SoftGreen to Green
        "Trả hàng" -> Color(0xFFF9EFE0) to UrgentInk
        else -> Color(0xFFEEEAF4) to Color(0xFF4F3E6E)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, Rule),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(shape = RoundedCornerShape(6.dp), color = badgeBg) {
                    Text(
                        row.group,
                        color = badgeFg,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (row.group == "Nhận hàng") {
                        TextButton(
                            onClick = onReceipt,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("Chi tiết") }
                    } else {
                        TextButton(
                            onClick = onEdit,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("Sửa") }
                        TextButton(
                            onClick = onDelete,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("Xóa", color = UrgentInk) }
                    }
                }
            }
            Text(row.title, style = MaterialTheme.typography.titleMedium, color = Ink)
            Text(row.detail, style = MaterialTheme.typography.bodyMedium, color = SecondaryInk)
        }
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
        if (report == null) {
            DateButton(date, { date = it; problem = "" }, "Ngày", !model.busy)
        } else {
            Hint("Tháng " + report.month)
            FormField("Tên người báo", person, { person = it; problem = "" }, enabled = !model.busy)
        }
        FormField("Số lượng", qty, { qty = it; problem = "" }, numeric = true, enabled = !model.busy)
        if (work != null) FormField("Ghi chú", note, { note = it; problem = "" }, enabled = !model.busy)
        if (delivery != null && client) MoneyField("Tiền công lần trả (₫)", fee, { fee = it; problem = "" }, enabled = !model.busy)
    }
}
