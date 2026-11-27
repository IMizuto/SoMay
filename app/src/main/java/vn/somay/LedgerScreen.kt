package vn.somay

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.text.Normalizer

fun Book.forSource(client: Boolean): Book {
    val slips = receipts.filter { it.client == client }
    val ids = slips.map { it.id }.toSet()
    val items = lines.filter { it.receiptId in ids }
    val keys = items.map { it.id }.toSet()
    return Book(slips, items, entries.filter { it.lineId in keys }, photos.filter { it.receiptId in ids },
        deliveries.filter { it.lineId in keys }, reports.filter { it.lineId in keys })
}

private fun fold(name: String) = Normalizer.normalize(name.lowercase(VIETNAMESE),Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"),"").replace('đ','d').trim()
private fun category(line: ReceiptLine) = line.categoryName ?: inferCategory(line.kind)
internal fun inferCategory(name: String): String {
    val common = listOf("Áo sơ mi","Áo thun","Áo dài","Áo khoác","Quần tây","Quần short","Quần jean","Chân váy","Váy","Đầm")
    return common.firstOrNull { (" "+fold(name)+" ").contains(" "+fold(it)+" ") } ?: name.trim()
}

fun Book.ledgerCsv(month: YearMonth, client: Boolean): String {
    val rows = month(month)
    val span = month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()
    val sent = deliveries.filter { it.date in span }.sortedWith(compareBy(Delivery::date, Delivery::id))
    val monthReports = reports.filter { it.month == month.toString() }.sortedWith(compareBy(Report::lineId, Report::person))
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
            append("\r\nPhiếu,Loại hàng,Size,Người báo,Số lượng\r\n")
            monthReports.forEach {
                val l = linesById.getValue(it.lineId)
                append("${l.receiptId},${csvText(l.kind)},${csvText(l.size)},${csvText(it.person)},${it.qty}\r\n")
            }
        }
    }
}

@Composable
internal fun Picker(label:String, choices: List<Pair<String,String>>, value:String, change:(String)->Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SecondaryAction(choices.firstOrNull { it.first==value }?.second ?: label,{open=true},choices.isNotEmpty())
        DropdownMenu(expanded=open,onDismissRequest={open=false}) {
            choices.forEach { (key,title)-> DropdownMenuItem(text={Text(title)},onClick={open=false;change(key)}) }
        }
    }
}

@Composable
fun LedgerScreen(book:Book, section:String, client:Boolean, day:Long, month:YearMonth, model:BookViewModel,
                 onReceipt:(Long)->Unit,onExport:()->Unit) {
    val monthly=section=="Tổng tháng"
    val start=month.atDay(1).toEpochDay()
    val end=if(monthly) month.atEndOfMonth().toEpochDay() else day
    val lots=book.lines.filter { book.receiptsById.getValue(it.receiptId).date<=end }
    val collator = remember { java.text.Collator.getInstance(VIETNAMESE) }
    val kinds=lots.map(::category).distinctBy(::fold).sortedWith(collator)
    var kind by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableLongStateOf(0L) }
    val matches=lots.filter { fold(category(it))==fold(kind) }
        .sortedWith(compareBy(collator, ReceiptLine::kind).thenBy(collator, ReceiptLine::size).thenBy(ReceiptLine::receiptId))
    val line=matches.singleOrNull() ?: matches.find { it.id==id }
    Screen {
        Heading(section)
        if(monthly) {
            val rows=book.month(month)
            val returns=book.deliveries.filter { it.date in start..end }
            PaperBox {
                Subheading("Mẹ đã may "+number(rows.sumOf { it.quantity })+" món")
                Text("Tiền công "+money(if(client) returns.sumOf { (it.fee ?: 0L).toBigInteger() } else rows.sumOf { it.amount }))
                if(client && returns.any { it.fee==null }) Hint("Có "+returns.count { it.fee==null }+" lần trả chờ ghi tiền")
            }
            var table by rememberSaveable { mutableStateOf(false) }
            SecondaryAction(if(table) "Thu gọn bảng tháng" else "Xem bảng tổng kết tháng",{table=!table})
            if(table) {
                val keys=(rows.map { it.key }+returns.map { book.linesById.getValue(it.lineId).key }).distinct()
                for(k in keys) {
                    val row=rows.find { it.key==k }
                    val l=book.lines.first { it.key==k }
                    val slips=returns.filter { book.linesById.getValue(it.lineId).key==k }
                    PaperBox {
                        Subheading(l.kind+" · "+sizeLabel(l.size))
                        Text("Mẹ đã may "+number(row?.quantity ?: 0)+" món")
                        if(client) Text("Tiền đã ghi sau khi trả "+money(slips.sumOf { (it.fee ?: 0L).toBigInteger() }))
                        else if(row!=null) {
                            row.prices.forEach { (price,items)-> Text(number(items.sumOf { it.entry.quantity.toLong() })+" × "+money(price)) }
                            Text("Thành tiền "+money(row.amount))
                        }
                        row?.work?.forEach { w->Text(fullDate(w.entry.date)+" · "+w.entry.quantity+" món · Phiếu "+w.line.receiptId) }
                    }
                }
            }
        } else {
            val cutoff=YearMonth.from(LocalDate.ofEpochDay(day)).let { if(day==it.atEndOfMonth().toEpochDay()) it else it.minusMonths(1) }.toString()
            val left=lots.sumOf { l->(l.planned-book.entriesByLine[l.id].orEmpty().filter { it.date<=day }.sumOf { it.quantity.toLong() }-
                book.reports.filter { it.lineId==l.id && it.month<=cutoff }.sumOf { it.qty.toLong() }).coerceAtLeast(0) }
            Text("Còn "+number(left)+" món chưa ghi nhận đã may",color=UrgentInk,style=MaterialTheme.typography.titleMedium)
        }
        Picker("Chọn loại hàng",kinds.map { it to it },kind){kind=it;id=0}
        if(matches.size>1) Picker("Chọn mẫu, size và phiếu",matches.map { it.id.toString() to "${it.kind} · ${sizeLabel(it.size)} · Phiếu ${it.receiptId}" },id.toString()){id=it.toLong()}
        if(lots.isEmpty()) Hint("Chưa có hàng nhận trong kỳ này.")
        if(line!=null) key(line.id) {
            val focus = LocalFocusManager.current
            val work=book.entriesByLine[line.id].orEmpty()
            val made=work.filter { it.date<=end }.sumOf { it.quantity.toLong() }
            val returns=book.deliveries.filter { it.lineId==line.id }
            Subheading(line.kind+" · "+sizeLabel(line.size))
            if(line.urgent) UrgentMark()
            if(section=="Ghi may") {
                val old = work.find { it.date == day }
                val oldText = old?.quantity?.toString().orEmpty()
                val oldNote = old?.note.orEmpty()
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
                    val actionLabel = if (parsedQty == 0 && old != null) "Xóa ghi chép ngày này" else "Lưu số may"
                    PrimaryAction(actionLabel, onClick = {
                        val qtyValue = if (count.isBlank()) 0 else count.toIntOrNull()
                        if (qtyValue == null || qtyValue < 0) {
                            problem = "Số lượng quá lớn hoặc không hợp lệ."
                            return@PrimaryAction
                        }
                        if (qtyValue == 0 && old == null) {
                            problem = "Nhập số món đã may lớn hơn 0."
                            return@PrimaryAction
                        }
                        val others = work.filter { it.date != day }
                        val totalProjected = others.sumOf { it.quantity.toLong() } + qtyValue
                        if (totalProjected > line.planned) {
                            problem = "Tổng số may (${number(totalProjected)}) vượt số nhận (${number(line.planned)} món)."
                            return@PrimaryAction
                        }
                        val projectedWork = others + WorkEntry(line.id, day, qtyValue, note.trim())
                        val deliveryConflict = returns.any { d ->
                            projectedWork.filter { it.date <= d.date }.sumOf { it.quantity.toLong() } <
                                returns.filter { it.date <= d.date }.sumOf { it.qty.toLong() }
                        }
                        if (deliveryConflict) {
                            problem = "Số may phải đủ cho các phiếu đã trả hàng."
                            return@PrimaryAction
                        }
                        focus.clearFocus()
                        val row = WorkEntry(line.id, day, qtyValue, note.trim())
                        val successMsg = if (qtyValue == 0) "Đã xóa ghi chép ngày." else "Đã lưu số may."
                        model.task("Chưa lưu được số may.", successMsg) { model.store.recordWork(row) }
                    }, enabled = !model.busy && dirty)
                    if (dirty) {
                        SecondaryAction("Hoàn tác thay đổi", onClick = {
                            count = oldText
                            note = oldNote
                            problem = ""
                        }, enabled = !model.busy)
                    }
                    Hint("Đã lưu ${number(old?.quantity ?: 0)} món ngày ${fullDate(day)} · Tổng đã may ${number(book.done(line.id))}/${number(line.planned)}")
                }
            } else if(!monthly) {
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
                PrimaryAction("Lưu phiếu trả", {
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
                    val row = Delivery(lineId = line.id, date = day, qty = qtyValue)
                    model.task("Chưa lưu được phiếu trả.", "Đã ghi trả hàng.", { qty = ""; deliveryProblem = "" }) {
                        model.store.deliver(row)
                    }
                }, !model.busy && maxDeliverable > 0L)
                for(row in returns.filter { it.date==day }) key(row.id) {
                    PaperBox {
                        val feeLabel = if (client) row.fee?.let { " · ${money(it)}" } ?: " · Chờ ghi tiền" else ""
                        Text("Đã trả ${number(row.qty)} món$feeLabel")
                        if(client){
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
                val logs=work.filter { it.date in start..end }.sortedBy { it.date }
                val own=logs.sumOf { it.quantity.toLong() }
                val reports=book.reports.filter { it.lineId==line.id }
                val rawOpening = line.planned - work.filter { it.date < start }.sumOf { it.quantity.toLong() } -
                    reports.filter { it.month < month.toString() }.sumOf { it.qty.toLong() }
                val opening = rawOpening.coerceAtLeast(0L)
                val current=reports.filter { it.month==month.toString() }
                val diff=opening-own-current.sumOf { it.qty.toLong() }
                Subheading("Mẹ đã may ${number(own)} / ${number(opening)} món")
                if (rawOpening < 0L) {
                    Hint("Các tháng trước đã vượt ${number(-rawOpening)} món so với số nhận.")
                }
                if(!client) Text(money(line.price)+"/món · Thành tiền "+money(line.price.toBigInteger()*own.toBigInteger()))
                Text(when {diff<0->"Báo thừa ${number(-diff)} món";diff==0L->"Đã khớp số lượng";current.isEmpty()->"Còn ${number(diff)} món cần đối soát";else->"Báo thiếu ${number(diff)} món"})
                current.forEach {Text(it.person+" báo ${number(it.qty)} món")}
                var open by rememberSaveable { mutableStateOf(false) }
                SecondaryAction("Nhập hoặc sửa báo cáo",{open=!open})
                if(open){
                    var person by rememberSaveable {mutableStateOf("")}
                    var qty by rememberSaveable {mutableStateOf("")}
                    var reportProblem by rememberSaveable { mutableStateOf("") }
                    FormField("Tên người báo",person,{person=it;reportProblem=""})
                    FormField("Tổng số món người này báo",qty,{qty=it;reportProblem=""},numeric=true)
                    FormProblem(reportProblem)
                    PrimaryAction("Lưu báo cáo",{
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
                        val name = current.find { cleanName(it.person).equals(cleaned, ignoreCase = true) }?.person ?: cleaned
                        val row = Report(line.id, month.toString(), name, qtyValue)
                        focus.clearFocus()
                        model.task("Chưa lưu được báo cáo.", "Đã lưu báo cáo.", { open = false; person = ""; qty = "" }) {
                            model.store.recordReport(row)
                        }
                    }, !model.busy)
                }
                logs.forEach { Text(fullDate(it.date)+" · Mẹ may "+it.quantity+" món"+if(it.note.isBlank()) "" else " · "+it.note) }
            }
            SecondaryAction("Mở phiếu nhận "+line.receiptId,{onReceipt(line.receiptId)})
        }
        if(monthly) SecondaryAction("Xuất bảng tháng (CSV)",onExport)
    }
}
