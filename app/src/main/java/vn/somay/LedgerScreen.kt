package vn.somay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.math.BigInteger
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
fun LedgerScreen(
    book: Book,
    section: String,
    client: Boolean,
    day: Long,
    month: YearMonth,
    model: BookViewModel,
    onReceipt: (Long) -> Unit,
    onMonth: (YearMonth) -> Unit = {},
    onExport: () -> Unit,
) {
    val monthly = section == "Tổng kết"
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
    var search by rememberSaveable { mutableStateOf("") }
    var onlyPending by rememberSaveable { mutableStateOf(false) }
    var expandedGroupId by rememberSaveable { mutableStateOf("") }

    Screen {
        if (monthly) {
            MonthOverviewBlock(book, month, start, end, client, onMonth)
        } else if (section == "Ghi may") {
            val cutoff = YearMonth.from(LocalDate.ofEpochDay(day))
                .let { if (day == it.atEndOfMonth().toEpochDay()) it else it.minusMonths(1) }.toString()
            val left = groups.sumOf { g ->
                val idSet = g.lineIds.toSet()
                val doneByDay = book.entries.filter { it.lineId in idSet && it.date <= day }.sumOf { it.quantity.toLong() }
                val reportedByCutoff = book.reports.filter { it.lineId in idSet && it.month <= cutoff }.sumOf { it.qty.toLong() }
                (g.planned - doneByDay - reportedByCutoff).coerceAtLeast(0L)
            }
            PaperBox(containerColor = if (left > 0L) SurfaceWhite else SoftGreen) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (left > 0L) "Còn ${number(left)} món chưa ghi nhận" else "✓ Đã ghi xong toàn bộ hàng nhận",
                        color = if (left > 0L) UrgentInk else Green,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Hint("${groups.size} mẫu")
                }
            }
        } else {
            val totalReady = groups.sumOf { g ->
                val idSet = g.lineIds.toSet()
                val made = book.entries.filter { it.lineId in idSet && it.date <= day }.sumOf { it.quantity.toLong() }
                val sent = book.deliveries.filter { it.lineId in idSet && it.date <= day }.sumOf { it.qty.toLong() }
                (made - sent).coerceAtLeast(0L)
            }
            PaperBox(containerColor = if (totalReady > 0L) SurfaceWhite else SoftGreen) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (totalReady > 0L) "Chờ trả ngày ${shortDate(day)}: ${number(totalReady)} món" else "Không còn hàng chờ trả",
                        color = if (totalReady > 0L) UrgentInk else Green,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Hint("${groups.size} mẫu")
                }
            }
        }

        if (lots.isEmpty()) {
            Hint("Chưa có hàng nhận trong kỳ này.")
        } else {
            if (groups.size > 4) {
                FormField("Tìm mẫu hoặc size", search, { search = it })
            }
            if (!monthly) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val chipColors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Green,
                        selectedLabelColor = SurfaceWhite,
                        containerColor = SurfaceWhite,
                        labelColor = SecondaryInk,
                    )
                    FilterChip(
                        selected = !onlyPending,
                        onClick = { onlyPending = false },
                        label = { Text("Tất cả (${groups.size})") },
                        colors = chipColors,
                    )
                    FilterChip(
                        selected = onlyPending,
                        onClick = { onlyPending = true },
                        label = { Text(if (section == "Ghi may") "Chưa may xong" else "Đang chờ trả") },
                        colors = chipColors,
                    )
                }
            }

            val query = search.trim()
            val filtered = groups.filter { g ->
                val matchesSearch = query.isEmpty() || "${g.kind} ${g.size}".contains(query, ignoreCase = true)
                if (!matchesSearch) return@filter false
                if (!onlyPending || monthly) return@filter true
                val idSet = g.lineIds.toSet()
                val work = book.entries.filter { it.lineId in idSet }
                if (section == "Ghi may") {
                    work.sumOf { it.quantity.toLong() } < g.planned || work.any { it.date == day }
                } else {
                    val made = work.filter { it.date <= day }.sumOf { it.quantity.toLong() }
                    val returns = book.deliveries.filter { it.lineId in idSet }
                    val ready = made - returns.filter { it.date <= day }.sumOf { it.qty.toLong() }
                    ready > 0L || returns.any { it.date == day }
                }
            }.let { list ->
                when {
                    section == "Ghi may" -> list.sortedWith(
                        compareByDescending<ItemGroup> { g ->
                            val idSet = g.lineIds.toSet()
                            val rem = g.planned - book.entries.filter { it.lineId in idSet }.sumOf { it.quantity.toLong() }
                            rem > 0L && g.lines.any { it.urgent && book.done(it.id) < it.planned }
                        }.thenByDescending { g ->
                            val idSet = g.lineIds.toSet()
                            g.planned - book.entries.filter { it.lineId in idSet }.sumOf { it.quantity.toLong() } > 0L
                        }.thenBy(collator, ItemGroup::kind).thenBy(collator, ItemGroup::size),
                    )
                    !monthly -> list.sortedWith(
                        compareByDescending<ItemGroup> { g ->
                            val idSet = g.lineIds.toSet()
                            val made = book.entries.filter { it.lineId in idSet && it.date <= day }.sumOf { it.quantity.toLong() }
                            val sent = book.deliveries.filter { it.lineId in idSet && it.date <= day }.sumOf { it.qty.toLong() }
                            made - sent > 0L
                        }.thenBy(collator, ItemGroup::kind).thenBy(collator, ItemGroup::size),
                    )
                    else -> list.sortedWith(
                        compareByDescending<ItemGroup> { g ->
                            val idSet = g.lineIds.toSet()
                            book.entries.any { it.lineId in idSet && it.date in start..end } ||
                                book.deliveries.any { it.lineId in idSet && it.date in start..end }
                        }.thenBy(collator, ItemGroup::kind).thenBy(collator, ItemGroup::size),
                    )
                }
            }

            if (filtered.isEmpty()) {
                Hint("Không có mẫu hàng phù hợp.")
            }

            for (group in filtered) {
                key(group.id) {
                    val isExpanded = expandedGroupId == group.id
                    val toggleExpand = {
                        expandedGroupId = if (isExpanded) "" else group.id
                    }
                    when {
                        section == "Ghi may" -> WorkGroupCard(
                            book = book,
                            group = group,
                            day = day,
                            expanded = isExpanded,
                            onToggleExpand = toggleExpand,
                            model = model,
                            onReceipt = onReceipt,
                        )
                        !monthly -> ReturnGroupCard(
                            book = book,
                            group = group,
                            client = client,
                            day = day,
                            expanded = isExpanded,
                            onToggleExpand = toggleExpand,
                            model = model,
                            onReceipt = onReceipt,
                        )
                        else -> MonthGroupCard(
                            book = book,
                            group = group,
                            client = client,
                            start = start,
                            end = end,
                            month = month,
                            expanded = isExpanded,
                            onToggleExpand = toggleExpand,
                            model = model,
                            onReceipt = onReceipt,
                        )
                    }
                }
            }
        }

        if (monthly) SecondaryAction("Xuất bảng tháng (CSV)", onExport)
    }
}

@Composable
private fun MonthOverviewBlock(
    book: Book,
    month: YearMonth,
    start: Long,
    end: Long,
    client: Boolean,
    onMonth: (YearMonth) -> Unit,
) {
    val rows = book.month(month)
    val returns = book.deliveries.filter { it.date in start..end }
    val summary = remember(book, month, client) { book.monthSummary(month, client) }
    PaperBox(containerColor = SoftGreen, borderColor = SoftGreen) {
        Subheading("Mẹ đã may " + number(summary.totalQuantity) + " món")
        Text(
            "Tổng tiền công: " + money(summary.totalAmount),
            style = MaterialTheme.typography.headlineMedium,
            color = Green,
        )
        if (client) {
            if (summary.deliveredFee > BigInteger.ZERO && summary.estimatedFee > BigInteger.ZERO) {
                Hint("Đã ghi khi trả: ${money(summary.deliveredFee)} · Tạm tính theo đơn giá: ${money(summary.estimatedFee)}")
            } else if (summary.estimatedFee > BigInteger.ZERO && summary.deliveredFee == BigInteger.ZERO) {
                Hint("Đang tạm tính theo đơn giá khi nhận hàng.")
            }
            if (summary.pendingFeeCount > 0) {
                Hint("Có ${summary.pendingFeeCount} lần trả chờ ghi tiền.")
            }
        }
        if (summary.unpricedQuantity > 0L) {
            Text(
                "Có ${number(summary.unpricedQuantity)} món đã may chưa có đơn giá" +
                    if (client) " hoặc chưa ghi tiền trả hàng." else ".",
                color = UrgentInk,
            )
        }
    }
    if (rows.isEmpty() && returns.isEmpty()) {
        val latestWorkDay = book.entries.maxOfOrNull(WorkEntry::date)
        val latestMonth = latestWorkDay?.let { YearMonth.from(LocalDate.ofEpochDay(it)) }
        if (latestMonth != null && latestMonth != month) {
            SecondaryAction(
                label = "Xem tháng ${latestMonth.monthValue}/${latestMonth.year} (có ghi chép)",
                onClick = { onMonth(latestMonth) },
            )
        }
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
                    val slipFee = slips.sumOf { (it.fee ?: 0L).toBigInteger() }
                    if (slipFee > BigInteger.ZERO) {
                        Text("Tiền đã ghi sau khi trả: " + money(slipFee))
                    } else if (row != null && row.amount > BigInteger.ZERO) {
                        Text("Tạm tính theo đơn giá: " + money(row.amount))
                    } else {
                        Text("Chưa ghi tiền công", color = UrgentInk)
                    }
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
}

@Composable
private fun WorkGroupCard(
    book: Book,
    group: ItemGroup,
    day: Long,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    model: BookViewModel,
    onReceipt: (Long) -> Unit,
) {
    val focus = LocalFocusManager.current
    val lineIdSet = remember(group) { group.lineIds.toSet() }
    val work = book.entries.filter { it.lineId in lineIdSet }
    val returns = book.deliveries.filter { it.lineId in lineIdSet }
    val totalDone = work.sumOf { it.quantity.toLong() }
    val remainingTotal = (group.planned - totalDone).coerceAtLeast(0L)
    val hasUrgent = group.lines.any { it.urgent && book.done(it.id) < it.planned }

    val todayEntries = work.filter { it.date == day }
    val oldQty = todayEntries.sumOf { it.quantity.toLong() }
    val oldText = if (oldQty > 0L) oldQty.toString() else ""
    val oldNote = todayEntries.firstOrNull { it.note.isNotBlank() }?.note.orEmpty()

    val maxForDay = group.lines.sumOf { l ->
        val otherDone = book.entriesByLine[l.id].orEmpty().filter { it.date != day }.sumOf { it.quantity.toLong() }
        (l.planned - otherDone).coerceAtLeast(0L)
    }
    val canFinishToday = (maxForDay - oldQty).coerceAtLeast(0L)

    var count by rememberSaveable(oldText, oldNote) { mutableStateOf(oldText) }
    var note by rememberSaveable(oldText, oldNote) { mutableStateOf(oldNote) }
    var problem by rememberSaveable(oldText, oldNote) { mutableStateOf("") }
    val parsedQty = if (count.isBlank()) 0 else count.toIntOrNull()
    val dirty = count != oldText || note.trim() != oldNote

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = SurfaceWhite,
        border = BorderStroke(if (expanded) 1.5.dp else 1.dp, if (expanded) Green else Rule),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { onToggleExpand() },
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Subheading(group.label)
                    if (remainingTotal == 0L) {
                        Text(
                            "✓ Đã may xong đủ ${number(group.planned)} món",
                            color = Green,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        Text("Đã may ${number(totalDone)}/${number(group.planned)} món · Còn ${number(remainingTotal)} món")
                    }
                    if (oldQty > 0L) {
                        Hint("Ngày ${shortDate(day)}: đã ghi ${number(oldQty)} món" + if (oldNote.isBlank()) "" else " · $oldNote")
                    }
                }
                if (hasUrgent) UrgentMark()
            }

            if (canFinishToday > 0L) {
                val completeTotal = (oldQty + canFinishToday).toInt()
                val completeLabel = if (canFinishToday == 1L) "Đã may xong (1 món)" else "Đã may xong (còn ${number(canFinishToday)})"
                val onCompleteAll = {
                    focus.clearFocus()
                    problem = ""
                    model.task("Chưa lưu được số may.", "Đã ghi nhận may xong.") {
                        model.store.recordWorkForGroup(group.lineIds, day, completeTotal, note.trim())
                    }
                }
                if (canFinishToday == 1L) {
                    PrimaryAction(completeLabel, onClick = onCompleteAll, enabled = !model.busy)
                    if (!expanded) {
                        TextButton(onClick = onToggleExpand, enabled = !model.busy) {
                            Text("Ghi chú / Xem đợt nhận")
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCompleteAll,
                            enabled = !model.busy,
                            modifier = Modifier.weight(1.35f).heightIn(min = 50.dp),
                            shape = MaterialTheme.shapes.small,
                        ) { Text(completeLabel) }
                        OutlinedButton(
                            onClick = onToggleExpand,
                            enabled = !model.busy,
                            modifier = Modifier.weight(0.95f).heightIn(min = 50.dp),
                            shape = MaterialTheme.shapes.small,
                        ) { Text(if (expanded) "Thu gọn" else "Nhập số") }
                    }
                }
            } else if (!expanded) {
                TextButton(onClick = onToggleExpand, enabled = !model.busy) {
                    Text(if (oldQty > 0L) "Sửa số ngày ${shortDate(day)} / Đợt nhận" else "Xem đợt nhận")
                }
            }

            if (expanded) {
                if (canFinishToday > 1L || oldQty > 0L) {
                    HorizontalDivider(color = Rule)
                    FormField(
                        "Số đã may ngày ${shortDate(day)}",
                        count,
                        { count = it; problem = "" },
                        numeric = true,
                        enabled = !model.busy,
                    )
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
                }
                ReceiptLinksBlock(book, group, onReceipt)
            }
        }
    }
}

@Composable
private fun ReturnGroupCard(
    book: Book,
    group: ItemGroup,
    client: Boolean,
    day: Long,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    model: BookViewModel,
    onReceipt: (Long) -> Unit,
) {
    val focus = LocalFocusManager.current
    val lineIdSet = remember(group) { group.lineIds.toSet() }
    val work = book.entries.filter { it.lineId in lineIdSet }
    val made = work.filter { it.date <= day }.sumOf { it.quantity.toLong() }
    val returns = book.deliveries.filter { it.lineId in lineIdSet }
    val hasUrgent = group.lines.any { it.urgent && book.done(it.id) < it.planned }

    val readyAtDay = (made - returns.filter { it.date <= day }.sumOf { it.qty.toLong() }).coerceAtLeast(0L)
    val checkDates = (returns.filter { it.date >= day }.map(Delivery::date) + day).distinct()
    val maxDeliverable = checkDates.minOf { checkDate ->
        val madeByCheck = work.filter { it.date <= checkDate }.sumOf { it.quantity.toLong() }
        val deliveredByCheck = returns.filter { it.date <= checkDate }.sumOf { it.qty.toLong() }
        madeByCheck - deliveredByCheck
    }.coerceAtLeast(0L)
    val todayReturns = returns.filter { it.date == day }

    var qty by rememberSaveable { mutableStateOf("") }
    var deliveryProblem by rememberSaveable { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = SurfaceWhite,
        border = BorderStroke(if (expanded) 1.5.dp else 1.dp, if (expanded) Green else Rule),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { onToggleExpand() },
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Subheading(group.label)
                    Text(
                        if (readyAtDay > 0L) "Chờ trả tại ngày ${shortDate(day)}: ${number(readyAtDay)} món"
                        else "Chờ trả: 0 món",
                        color = if (readyAtDay > 0L) UrgentInk else SecondaryInk,
                    )
                    if (maxDeliverable < readyAtDay) {
                        Hint("Các ngày sau đã trả ${number(readyAtDay - maxDeliverable)} món, tối đa trả thêm là ${number(maxDeliverable)} món.")
                    }
                }
                if (hasUrgent) UrgentMark()
            }

            if (maxDeliverable > 0L) {
                val quickReturn = {
                    focus.clearFocus()
                    deliveryProblem = ""
                    model.task("Chưa lưu được lần trả hàng.", "Đã ghi trả hàng.", { qty = "" }) {
                        model.store.deliverForGroup(group.lineIds, day, maxDeliverable.toInt())
                    }
                }
                if (maxDeliverable == 1L) {
                    PrimaryAction("Đã trả xong (1 món)", onClick = quickReturn, enabled = !model.busy)
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = quickReturn,
                            enabled = !model.busy,
                            modifier = Modifier.weight(1.35f).heightIn(min = 50.dp),
                            shape = MaterialTheme.shapes.small,
                        ) { Text("Trả hết (${number(maxDeliverable)})") }
                        OutlinedButton(
                            onClick = onToggleExpand,
                            enabled = !model.busy,
                            modifier = Modifier.weight(0.95f).heightIn(min = 50.dp),
                            shape = MaterialTheme.shapes.small,
                        ) { Text(if (expanded) "Thu gọn" else "Nhập số") }
                    }
                }
            }

            if (expanded && maxDeliverable > 1L) {
                HorizontalDivider(color = Rule)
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
                }, !model.busy)
            }

            for (row in todayReturns) key(row.id) {
                HorizontalDivider(color = Rule)
                val feeLabel = if (client) row.fee?.let { " · ${money(it)}" } ?: " · Chờ ghi tiền" else ""
                Text("Đã trả ngày ${shortDate(day)}: ${number(row.qty)} món$feeLabel", fontWeight = FontWeight.Medium)
                if (client) {
                    val savedFee = row.fee?.toString().orEmpty()
                    var fee by rememberSaveable(row.fee) { mutableStateOf(savedFee) }
                    var feeProblem by rememberSaveable(row.id) { mutableStateOf("") }
                    val feeDirty = fee != savedFee
                    MoneyField("Tiền công lần trả (₫)", fee, { fee = it; feeProblem = "" }, enabled = !model.busy)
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

            if (expanded) {
                ReceiptLinksBlock(book, group, onReceipt)
            }
        }
    }
}

@Composable
private fun MonthGroupCard(
    book: Book,
    group: ItemGroup,
    client: Boolean,
    start: Long,
    end: Long,
    month: YearMonth,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    model: BookViewModel,
    onReceipt: (Long) -> Unit,
) {
    val focus = LocalFocusManager.current
    val lineIdSet = remember(group) { group.lineIds.toSet() }
    val work = book.entries.filter { it.lineId in lineIdSet }
    val returns = book.deliveries.filter { it.lineId in lineIdSet }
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
    val monthRow = book.month(month).find { it.key == group.key }
    val monthSlipFee = returns.filter { it.date in start..end }.sumOf { (it.fee ?: 0L).toBigInteger() }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = SurfaceWhite,
        border = BorderStroke(if (expanded) 1.5.dp else 1.dp, if (expanded) Green else Rule),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { onToggleExpand() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Subheading(group.label)
                    Text("Mẹ đã may ${number(own)} / ${number(opening)} món")
                    if (!client) {
                        val amt = monthRow?.amount ?: BigInteger.ZERO
                        Text("Thành tiền: ${money(amt)}", color = Green, fontWeight = FontWeight.SemiBold)
                    } else {
                        when {
                            monthSlipFee > BigInteger.ZERO -> Text("Tiền công đã ghi khi trả: ${money(monthSlipFee)}", color = Green, fontWeight = FontWeight.SemiBold)
                            monthRow != null && monthRow.amount > BigInteger.ZERO -> Text("Tạm tính theo đơn giá: ${money(monthRow.amount)}", color = Green, fontWeight = FontWeight.SemiBold)
                            own > 0L -> Text("Chưa có đơn giá / tiền công", color = UrgentInk)
                        }
                    }
                }
                Text(if (expanded) "▾" else "›", color = Green, style = MaterialTheme.typography.titleMedium)
            }

            if (expanded) {
                HorizontalDivider(color = Rule)
                if (rawOpening < 0L) {
                    Hint("Các tháng trước đã vượt ${number(-rawOpening)} món so với số nhận.")
                }
                if (!client) {
                    if (monthRow != null) {
                        if (monthRow.prices.size == 1) {
                            Text("Đơn giá: ${money(monthRow.prices.keys.single())}/món")
                        } else {
                            monthRow.prices.forEach { (price, items) ->
                                Text("${number(items.sumOf { it.entry.quantity.toLong() })} món × ${money(price)}")
                            }
                        }
                    } else {
                        Text("Đơn giá: ${money(group.lines.last().price)}/món")
                    }
                }
                Text(
                    when {
                        diff < 0 -> "Báo thừa ${number(-diff)} món"
                        diff == 0L -> "Đã khớp số lượng"
                        current.isEmpty() -> "Còn ${number(diff)} món chưa tổng kết"
                        else -> "Báo thiếu ${number(diff)} món"
                    },
                )
                current.forEach { (personName, qty) -> Text("$personName báo ${number(qty)} món") }

                var openReport by rememberSaveable { mutableStateOf(false) }
                SecondaryAction(if (openReport) "Đóng form báo cáo" else "Nhập hoặc sửa báo cáo", { openReport = !openReport })
                if (openReport) {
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
                        model.task("Chưa lưu được báo cáo.", "Đã lưu báo cáo.", { openReport = false; person = ""; qty = "" }) {
                            model.store.recordReportForGroup(group.lineIds, month.toString(), cleaned, qtyValue)
                        }
                    }, !model.busy)
                }

                monthWork.groupBy { it.date }.toSortedMap().forEach { (workDay, entriesOnDay) ->
                    val qtyOnDay = entriesOnDay.sumOf { it.quantity.toLong() }
                    val notesOnDay = entriesOnDay.mapNotNull { it.note.trim().ifEmpty { null } }.distinct().joinToString(" · ")
                    Text("${fullDate(workDay)} · Mẹ may ${number(qtyOnDay)} món" + if (notesOnDay.isBlank()) "" else " · $notesOnDay")
                }

                ReceiptLinksBlock(book, group, onReceipt)
            }
        }
    }
}

@Composable
private fun ReceiptLinksBlock(book: Book, group: ItemGroup, onReceipt: (Long) -> Unit) {
    if (group.lines.size == 1) {
        val onlyLine = group.lines.single()
        val recDate = book.receiptsById.getValue(onlyLine.receiptId).date
        SecondaryAction("Xem đợt nhận ngày ${fullDate(recDate)}", { onReceipt(onlyLine.receiptId) })
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
