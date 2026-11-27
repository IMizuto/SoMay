package vn.somay

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth

fun Book.forSource(client: Boolean): Book {
    val slips = receipts.filter { it.client == client }
    val ids = slips.map { it.id }.toSet()
    val items = lines.filter { it.receiptId in ids }
    val keys = items.map { it.id }.toSet()
    return Book(
        slips,
        items,
        entries.filter { it.lineId in keys },
        photos.filter { it.receiptId in ids },
        deliveries.filter { it.lineId in keys },
        reports.filter { it.lineId in keys },
    )
}

private fun fold(name: String) = Normalizer.normalize(name.lowercase(VIETNAMESE), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace('đ', 'd').trim()

internal fun inferCategory(name: String): String {
    val common = listOf("Áo sơ mi", "Áo thun", "Áo dài", "Áo khoác", "Quần tây", "Quần short", "Quần jean", "Chân váy", "Váy", "Đầm")
    return common.firstOrNull { (" " + fold(name) + " ").contains(" " + fold(it) + " ") } ?: name.trim()
}

private data class ItemGroup(
    val key: ItemKey,
    val kind: String,
    val size: String,
    val lines: List<ReceiptLine>,
) {
    val id: String get() = "${key.kind}\u0000${key.size}"
    val label: String get() = "$kind · ${sizeLabel(size)}"
    val planned: Long get() = lines.sumOf { it.planned.toLong() }
    val lineIds: List<Long> get() = lines.map(ReceiptLine::id)
}

fun Book.ledgerCsv(month: YearMonth, client: Boolean): String {
    val rows = month(month)
    val span = month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()
    val sent = deliveries.filter { it.date in span }.sortedWith(compareBy(Delivery::date, Delivery::id))
    val monthReports = reports.filter { it.month == month.toString() }
        .groupBy { linesById.getValue(it.lineId).key to cleanName(it.person).lowercase(VIETNAMESE) }
        .values
        .map { grouped ->
            val sample = linesById.getValue(grouped.first().lineId)
            Triple(sample.kind, sample.size, grouped.first().person to grouped.sumOf { it.qty.toLong() })
        }
        .sortedWith(compareBy({ it.first }, { it.second }, { it.third.first }))
    return buildString {
        if (!client) {
            append(monthCsv(rows))
        } else {
            append("\uFEFFLoại hàng,Size,Số lượng mẹ may\r\n")
            rows.forEach { append("${csvText(it.kind)},${csvText(it.size)},${it.quantity}\r\n") }
            append("Tổng đã may,,${rows.sumOf { it.quantity }}\r\n")
            if (sent.isNotEmpty()) {
                append("\r\nNgày trả,Loại hàng,Size,Số trả,Tiền công lần trả\r\n")
                sent.forEach {
                    val line = linesById.getValue(it.lineId)
                    val feeText = it.fee?.toString() ?: csvText("Chờ ghi tiền")
                    append("${fullDate(it.date)},${csvText(line.kind)},${csvText(line.size)},${it.qty},$feeText\r\n")
                }
                val totalQty = sent.sumOf { it.qty.toLong() }
                val totalFee = sent.sumOf { (it.fee ?: 0L).toBigInteger() }
                append("Tổng đã trả,,,$totalQty,$totalFee\r\n")
            }
        }
        if (monthReports.isNotEmpty()) {
            append("\r\nLoại hàng,Size,Người báo,Số lượng\r\n")
            monthReports.forEach { (kind, size, entry) ->
                append("${csvText(kind)},${csvText(size)},${csvText(entry.first)},${entry.second}\r\n")
            }
        }
    }
}

@Composable
internal fun Picker(label: String, choices: List<Pair<String, String>>, value: String, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SecondaryAction(choices.firstOrNull { it.first == value }?.second ?: label, { open = true }, choices.isNotEmpty())
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (key, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { open = false; change(key) })
            }
        }
    }
}

@Composable
fun LedgerScreen(
    book: Book,
    section: String,
    client: Boolean,
    day: Long,
    month: YearMonth,
    model: BookViewModel,
    onReceipt: (Long) -> Unit,
    onExport: () -> Unit,
) {
    val monthly = section == "Tổng tháng"
    val start = month.atDay(1).toEpochDay()
    val end = if (monthly) month.atEndOfMonth().toEpochDay() else day
    val lots = book.lines.filter { book.receiptsById.getValue(it.receiptId).date <= end }
    val collator = remember { java.text.Collator.getInstance(VIETNAMESE) }
    val groups = remember(lots, book.receiptsById) {
        lots.groupBy(ReceiptLine::key).map { (key, grouped) ->
            val ordered = grouped.sortedWith(compareBy({ book.receiptsById.getValue(it.receiptId).date }, { it.id }))
            val latest = ordered.last()
            ItemGroup(key, latest.kind, latest.size, ordered)
        }.sortedWith(compareBy(collator, ItemGroup::kind).thenBy(collator, ItemGroup::size))
    }
    var selectedGroupId by rememberSaveable { mutableStateOf("") }
    val group = groups.singleOrNull() ?: groups.find { it.id == selectedGroupId }

    Screen {
        Heading(section)
        if (monthly) {
            val rows = book.month(month)
            val returns = book.deliveries.filter { it.date in start..end }
            PaperBox {
                Subheading("Mẹ đã may " + number(rows.sumOf { it.quantity }) + " món")
                Text("Tiền công " + money(if (client) returns.sumOf { (it.fee ?: 0L).toBigInteger() } else rows.sumOf { it.amount }))
                if (client && returns.any { it.fee == null }) Hint("Có " + returns.count { it.fee == null } + " lần trả chờ ghi tiền")
            }
            var table by rememberSaveable { mutableStateOf(false) }
            SecondaryAction(if (table) "Thu gọn bảng tháng" else "Xem bảng tổng kết tháng", { table = !table })
            if (table) {
                val keys = (rows.map { it.key } + returns.map { book.linesById.getValue(it.lineId).key }).distinct()
                for (k in keys) {
                    val row = rows.find { it.key == k }
                    val sample = book.lines.last { it.key == k }
                    val slips = returns.filter { book.linesById.getValue(it.lineId).key == k }
                    PaperBox {
                        Subheading(sample.kind + " · " + sizeLabel(sample.size))
                        Text("Mẹ đã may " + number(row?.quantity ?: 0) + " món")
                        if (client) {
                            Text("Tiền đã ghi sau khi trả " + money(slips.sumOf { (it.fee ?: 0L).toBigInteger() }))
                        } else if (row != null) {
                            row.prices.forEach { (price, items) ->
                                Text(number(items.sumOf { it.entry.quantity.toLong() }) + " × " + money(price))
                            }
                            Text("Thành tiền " + money(row.amount))
                        }
                        row?.work?.groupBy { it.entry.date }?.toSortedMap()?.forEach { (workDay, items) ->
                            Text("${fullDate(workDay)} · ${number(items.sumOf { it.entry.quantity.toLong() })} món")
                        }
                    }
                }
            }
        } else {
            val cutoff = YearMonth.from(LocalDate.ofEpochDay(day))
                .let { if (day == it.atEndOfMonth().toEpochDay()) it else it.minusMonths(1) }.toString()
            val left = groups.sumOf { g ->
                val idSet = g.lineIds.toSet()
                val doneByDay = book.entries.filter { it.lineId in idSet && it.date <= day }.sumOf { it.quantity.toLong() }
                val reportedByCutoff = book.reports.filter { it.lineId in idSet && it.month <= cutoff }.sumOf { it.qty.toLong() }
                (g.planned - doneByDay - reportedByCutoff).coerceAtLeast(0L)
            }
            Text("Còn " + number(left) + " món chưa ghi nhận đã may", color = UrgentInk, style = MaterialTheme.typography.titleMedium)
        }

        Picker(
            label = "Chọn mẫu và size",
            choices = groups.map { it.id to it.label },
            value = group?.id.orEmpty(),
        ) { selectedGroupId = it }

        if (lots.isEmpty()) Hint("Chưa có hàng nhận trong kỳ này.")

        if (group != null) key(group.id) {
            val focus = LocalFocusManager.current
            val lineIdSet = remember(group) { group.lineIds.toSet() }
            val work = book.entries.filter { it.lineId in lineIdSet }
            val made = work.filter { it.date <= end }.sumOf { it.quantity.toLong() }
            val totalDone = work.sumOf { it.quantity.toLong() }
            val returns = book.deliveries.filter { it.lineId in lineIdSet }
            val hasUrgent = group.lines.any { it.urgent && book.done(it.id) < it.planned }

            Subheading(group.label)
            if (hasUrgent) UrgentMark()

            if (section == "Ghi may") {
                val todayEntries = work.filter { it.date == day }
                val oldQty = todayEntries.sumOf { it.quantity.toLong() }
                val oldText = if (oldQty > 0L) oldQty.toString() else ""
                val oldNote = todayEntries.firstOrNull { it.note.isNotBlank() }?.note.orEmpty()
                var count by rememberSaveable(oldText, oldNote) { mutableStateOf(oldText) }
                var note by rememberSaveable(oldText, oldNote) { mutableStateOf(oldNote) }
                var problem by rememberSaveable(oldText, oldNote) { mutableStateOf("") }
                val parsedQty = if (count.isBlank()) 0 else count.toIntOrNull()
                val dirty = count != oldText || note.trim() != oldNote

                PaperBox {
                    FormField("Hôm nay mẹ may được bao nhiêu?", count, { count = it; problem = "" }, numeric = true, enabled = !model.busy)
                    FormField("Ghi chú trong ngày", note, { note = it; problem = "" }, enabled = !model.busy)
                    FormProblem(problem)
                    if (dirty) {
                        Text("Có thay đổi chưa lưu", color = UrgentInk, style = MaterialTheme.typography.bodySmall)
                    }
                    val actionLabel = if (parsedQty == 0 && oldQty > 0L) "Xóa ghi chép ngày này" else "Lưu số may"
                    PrimaryAction(actionLabel, onClick = {
                        val qtyValue = if (count.isBlank()) 0 else count.toIntOrNull()
                        if (qtyValue == null || qtyValue < 0) {
                            problem = "Số lượng quá lớn hoặc không hợp lệ."
                            return@PrimaryAction
                        }
                        if (qtyValue == 0 && oldQty == 0L) {
                            problem = "Nhập số món đã may lớn hơn 0."
                            return@PrimaryAction
                        }
                        val others = work.filter { it.date != day }
                        val totalProjected = others.sumOf { it.quantity.toLong() } + qtyValue
                        if (totalProjected > group.planned) {
                            problem = "Tổng số may (${number(totalProjected)}) vượt số nhận (${number(group.planned)} món)."
                            return@PrimaryAction
                        }
                        val projectedWork = others + if (qtyValue > 0) listOf(WorkEntry(group.lines.first().id, day, qtyValue, note.trim())) else emptyList()
                        val deliveryConflict = returns.any { d ->
                            projectedWork.filter { it.date <= d.date }.sumOf { it.quantity.toLong() } <
                                returns.filter { it.date <= d.date }.sumOf { it.qty.toLong() }
                        }
                        if (deliveryConflict) {
                            problem = "Số may phải đủ cho các lần đã trả hàng."
                            return@PrimaryAction
                        }
                        focus.clearFocus()
                        val successMsg = if (qtyValue == 0) "Đã xóa ghi chép ngày." else "Đã lưu số may."
                        model.task("Chưa lưu được số may.", successMsg) {
                            model.store.recordWorkForGroup(group.lineIds, day, qtyValue, note.trim())
                        }
                    }, enabled = !model.busy && dirty)
                    if (dirty) {
                        SecondaryAction("Hoàn tác thay đổi", onClick = {
                            count = oldText
                            note = oldNote
                            problem = ""
                        }, enabled = !model.busy)
                    }
                    Hint("Đã lưu ${number(oldQty)} món ngày ${fullDate(day)} · Tổng đã may ${number(totalDone)}/${number(group.planned)}")
                }
            } else if (!monthly) {
                val readyAtDay = (made - returns.filter { it.date <= day }.sumOf { it.qty.toLong() }).coerceAtLeast(0L)
                val checkDates = (returns.filter { it.date >= day }.map(Delivery::date) + day).distinct()
                val maxDeliverable = checkDates.minOf { checkDate ->
                    val madeByCheck = work.filter { it.date <= checkDate }.sumOf { it.quantity.toLong() }
                    val deliveredByCheck = returns.filter { it.date <= checkDate }.sumOf { it.qty.toLong() }
                    madeByCheck - deliveredByCheck
                }.coerceAtLeast(0L)
                Text("Chờ trả tại ngày ${fullDate(day)}: ${number(readyAtDay)} món")
                if (maxDeliverable < readyAtDay) {
                    Hint("Các ngày sau đã trả ${number(readyAtDay - maxDeliverable)} món, tối đa có thể ghi trả thêm ngày này là ${number(maxDeliverable)} món.")
                }
                var qty by rememberSaveable { mutableStateOf("") }
                var deliveryProblem by rememberSaveable { mutableStateOf("") }
                FormField("Số món trả lần này", qty, { qty = it; deliveryProblem = "" }, numeric = true, enabled = !model.busy)
                FormProblem(deliveryProblem)
                PrimaryAction("Lưu trả hàng", {
                    val qtyValue = qty.toIntOrNull()
                    if (qtyValue == null || qtyValue <= 0) {
                        deliveryProblem = "Nhập số món trả lớn hơn 0."
                        return@PrimaryAction
                    }
                    if (qtyValue > maxDeliverable) {
                        deliveryProblem = "Tối đa có thể trả thêm ${number(maxDeliverable)} món tại ngày này."
                        return@PrimaryAction
                    }
                    focus.clearFocus()
                    model.task("Chưa lưu được lần trả hàng.", "Đã ghi trả hàng.", { qty = ""; deliveryProblem = "" }) {
                        model.store.deliverForGroup(group.lineIds, day, qtyValue)
                    }
                }, !model.busy && maxDeliverable > 0L)
                for (row in returns.filter { it.date == day }) key(row.id) {
                    PaperBox {
                        val feeLabel = if (client) row.fee?.let { " · ${money(it)}" } ?: " · Chờ ghi tiền" else ""
                        Text("Đã trả ${number(row.qty)} món$feeLabel")
                        if (client) {
                            val savedFee = row.fee?.toString().orEmpty()
                            var fee by rememberSaveable(row.fee) { mutableStateOf(savedFee) }
                            var feeProblem by rememberSaveable(row.id) { mutableStateOf("") }
                            val feeDirty = fee != savedFee
                            FormField("Tiền công lần trả (₫)", fee, { fee = it; feeProblem = "" }, numeric = true, enabled = !model.busy)
                            FormProblem(feeProblem)
                            if (feeDirty) {
                                Text("Tiền công chưa được lưu", color = UrgentInk, style = MaterialTheme.typography.bodySmall)
                            }
                            PrimaryAction("Lưu tiền công", onClick = {
                                val feeValue = if (fee.isBlank()) null else fee.toLongOrNull()
                                if (fee.isNotBlank() && (feeValue == null || feeValue < 0L)) {
                                    feeProblem = "Số tiền công quá lớn hoặc không hợp lệ."
                                    return@PrimaryAction
                                }
                                focus.clearFocus()
                                val update = row.copy(fee = feeValue)
                                model.task("Chưa lưu được tiền công.", "Đã lưu tiền công.") { model.store.deliver(update) }
                            }, enabled = !model.busy && feeDirty)
                        }
                    }
                }
            } else {
                val monthWork = work.filter { it.date in start..end }.sortedBy { it.date }
                val own = monthWork.sumOf { it.quantity.toLong() }
                val reports = book.reports.filter { it.lineId in lineIdSet }
                val rawOpening = group.planned - work.filter { it.date < start }.sumOf { it.quantity.toLong() } -
                    reports.filter { it.month < month.toString() }.sumOf { it.qty.toLong() }
                val opening = rawOpening.coerceAtLeast(0L)
                val current = reports.filter { it.month == month.toString() }
                    .groupBy { cleanName(it.person).lowercase(VIETNAMESE) }
                    .values
                    .map { grouped -> grouped.first().person to grouped.sumOf { it.qty.toLong() } }
                val diff = opening - own - current.sumOf { it.second }
                Subheading("Mẹ đã may ${number(own)} / ${number(opening)} món")
                if (rawOpening < 0L) {
                    Hint("Các tháng trước đã vượt ${number(-rawOpening)} món so với số nhận.")
                }
                if (!client) {
                    val monthRow = book.month(month).find { it.key == group.key }
                    if (monthRow != null) {
                        if (monthRow.prices.size == 1) {
                            val unitPrice = monthRow.prices.keys.single()
                            Text("${money(unitPrice)}/món · Thành tiền ${money(monthRow.amount)}")
                        } else {
                            monthRow.prices.forEach { (price, items) ->
                                Text("${number(items.sumOf { it.entry.quantity.toLong() })} món × ${money(price)}")
                            }
                            Text("Thành tiền ${money(monthRow.amount)}")
                        }
                    } else {
                        val unitPrice = group.lines.last().price
                        Text("${money(unitPrice)}/món · Thành tiền ${money(0)}")
                    }
                }
                Text(
                    when {
                        diff < 0 -> "Báo thừa ${number(-diff)} món"
                        diff == 0L -> "Đã khớp số lượng"
                        current.isEmpty() -> "Còn ${number(diff)} món cần đối soát"
                        else -> "Báo thiếu ${number(diff)} món"
                    },
                )
                current.forEach { (personName, qty) -> Text("$personName báo ${number(qty)} món") }
                var open by rememberSaveable { mutableStateOf(false) }
                SecondaryAction("Nhập hoặc sửa báo cáo", { open = !open })
                if (open) {
                    var person by rememberSaveable { mutableStateOf("") }
                    var qty by rememberSaveable { mutableStateOf("") }
                    var reportProblem by rememberSaveable { mutableStateOf("") }
                    FormField("Tên người báo", person, { person = it; reportProblem = "" })
                    FormField("Tổng số món người này báo", qty, { qty = it; reportProblem = "" }, numeric = true)
                    FormProblem(reportProblem)
                    PrimaryAction("Lưu báo cáo", {
                        val cleaned = cleanName(person)
                        val qtyValue = qty.toIntOrNull()
                        if (cleaned.isBlank()) {
                            reportProblem = "Nhập tên người báo."
                            return@PrimaryAction
                        }
                        if (qtyValue == null || qtyValue < 0) {
                            reportProblem = "Số lượng báo cáo không hợp lệ."
                            return@PrimaryAction
                        }
                        focus.clearFocus()
                        model.task("Chưa lưu được báo cáo.", "Đã lưu báo cáo.", { open = false; person = ""; qty = "" }) {
                            model.store.recordReportForGroup(group.lineIds, month.toString(), cleaned, qtyValue)
                        }
                    }, !model.busy)
                }
                monthWork.groupBy { it.date }.toSortedMap().forEach { (workDay, entriesOnDay) ->
                    val qtyOnDay = entriesOnDay.sumOf { it.quantity.toLong() }
                    val notesOnDay = entriesOnDay.mapNotNull { it.note.trim().ifEmpty { null } }.distinct().joinToString(" · ")
                    Text("${fullDate(workDay)} · Mẹ may ${number(qtyOnDay)} món" + if (notesOnDay.isBlank()) "" else " · $notesOnDay")
                }
            }

            if (group.lines.size == 1) {
                val onlyLine = group.lines.single()
                val recDate = book.receiptsById.getValue(onlyLine.receiptId).date
                SecondaryAction("Xem đợt nhận ngày ${fullDate(recDate)}", { onReceipt(onlyLine.receiptId) })
            } else {
                PaperBox {
                    Hint("Các đợt nhận của mẫu này (${group.lines.size} đợt · Tổng ${number(group.planned)} món)")
                    for (line in group.lines) {
                        val recDate = book.receiptsById.getValue(line.receiptId).date
                        TextButton(onClick = { onReceipt(line.receiptId) }) {
                            Text("Nhận ${fullDate(recDate)} · ${number(line.planned)} món ›")
                        }
                    }
                }
            }
        }
        if (monthly) SecondaryAction("Xuất bảng tháng (CSV)", onExport)
    }
}
