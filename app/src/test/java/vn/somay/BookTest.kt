package vn.somay

import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookTest {
    private val october = LocalDate.of(2026, 10, 31).toEpochDay()
    private val fifth = LocalDate.of(2026, 11, 5).toEpochDay()
    private val eighth = LocalDate.of(2026, 11, 8).toEpochDay()
    private val november = YearMonth.of(2026, 11)
    private val receipts = listOf(Receipt(1, october), Receipt(2, fifth))
    private val lines = listOf(
        ReceiptLine(10, 1, "Áo sơ mi", "M", 40, 12_000, "", true),
        ReceiptLine(20, 2, "  Áo  SƠ MI ", "m", 20, 14_000, "", false),
        ReceiptLine(30, 2, "Áo sơ mi", "L", 20, 12_000, "", false),
    )

    @Test
    fun combinesSameItemAndSizeAcrossRatesWhilePreservingDayAndReceipt() {
        val book = Book(receipts, lines, listOf(
            WorkEntry(10, october, 4, ""),
            WorkEntry(10, fifth, 10, "Sáng"),
            WorkEntry(10, eighth, 15, ""),
            WorkEntry(20, eighth, 5, ""),
        ))
        val row = book.month(november).single()
        assertEquals(30L, row.quantity)
        assertEquals("370000", row.amount.toString())
        assertEquals(setOf(12_000L, 14_000L), row.prices.keys)
        assertEquals(listOf(fifth, eighth, eighth), row.work.map { it.entry.date })
        assertEquals(listOf(1L, 1L, 2L), row.work.map { it.line.receiptId })
        assertEquals("48000", book.month(november.minusMonths(1)).single().amount.toString())
    }

    @Test
    fun keepsDifferentSizesSeparateAndUpdatesTotalsAfterEdits() {
        val book = Book(receipts, lines, listOf(
            WorkEntry(10, fifth, 8, ""),
            WorkEntry(30, eighth, 4, ""),
        ))
        val rows = book.month(november).associateBy(MonthLine::size)
        assertEquals(setOf("M", "L"), rows.keys)
        assertEquals("96000", rows.getValue("M").amount.toString())
        assertEquals("48000", rows.getValue("L").amount.toString())
        assertEquals(8L, book.done(10))
        val corrected = book.copy(lines = lines.map { if (it.id == 10L) it.copy(price = 10_000) else it })
        assertEquals("80000", corrected.month(november).single { it.size == "M" }.amount.toString())
    }

    @Test
    fun csvExportsOneRowForMultipleRatesAndProtectsFormulaLikeNames() {
        val book = Book(receipts, lines.map { it.copy(kind = "=Áo sơ mi", size = "M") }, listOf(
            WorkEntry(10, fifth, 25, ""),
            WorkEntry(20, eighth, 5, ""),
        ))
        val csv = monthCsv(book.month(november))
        assertTrue(csv.contains("\"'=Áo sơ mi\",\"M\",30,\"2 mức giá\",370000"))
        assertTrue(csv.contains("Tổng tháng,,30,,370000"))
    }

    @Test
    fun forSourceIsolatesStoreAndClientDataCompletely() {
        val mixed = Book(
            receipts = listOf(Receipt(1, fifth, client = false), Receipt(2, fifth, client = true)),
            lines = listOf(
                ReceiptLine(10, 1, "Áo sơ mi", "M", 10, 15_000, "", false),
                ReceiptLine(20, 2, "Đầm dự tiệc", "S", 5, 0, "", true),
            ),
            entries = listOf(WorkEntry(10, fifth, 4, ""), WorkEntry(20, eighth, 3, "")),
            photos = listOf(ReceiptPhoto("a.jpg", 1), ReceiptPhoto("b.jpg", 2)),
            deliveries = listOf(Delivery(1, 10, fifth, 2), Delivery(2, 20, eighth, 3, fee = 240_000)),
            reports = listOf(Report(10, "2026-11", "Lan", 4), Report(20, "2026-11", "Hà", 3)),
        )
        val storeBook = mixed.forSource(false)
        val clientBook = mixed.forSource(true)
        assertEquals(listOf(1L), storeBook.receipts.map { it.id })
        assertEquals(listOf(10L), storeBook.lines.map { it.id })
        assertEquals(listOf(10L), storeBook.entries.map { it.lineId })
        assertEquals(listOf("a.jpg"), storeBook.photos.map { it.filename })
        assertEquals(listOf(1L), storeBook.deliveries.map { it.id })
        assertEquals(listOf("Lan"), storeBook.reports.map { it.person })

        assertEquals(listOf(2L), clientBook.receipts.map { it.id })
        assertEquals(listOf(20L), clientBook.lines.map { it.id })
        assertEquals(listOf(20L), clientBook.entries.map { it.lineId })
        assertEquals(listOf("b.jpg"), clientBook.photos.map { it.filename })
        assertEquals(listOf(2L), clientBook.deliveries.map { it.id })
        assertEquals(listOf("Hà"), clientBook.reports.map { it.person })
    }

    @Test
    fun ledgerCsvSeparatesSectionsAndTotalsForClientFlow() {
        val clientBook = Book(
            receipts = listOf(Receipt(2, fifth, client = true)),
            lines = listOf(ReceiptLine(20, 2, "Đầm ôm", "M", 10, 0, "", false)),
            entries = listOf(WorkEntry(20, fifth, 6, "")),
            deliveries = listOf(
                Delivery(1, 20, fifth, 2, fee = 120_000),
                Delivery(2, 20, eighth, 3, fee = null),
            ),
            reports = listOf(Report(20, "2026-11", "Hà", 5)),
        )
        val csv = clientBook.ledgerCsv(november, client = true)
        assertTrue(csv.contains("\"Đầm ôm\",\"M\",6"))
        assertTrue(csv.contains("Tổng đã may,,6"))
        assertTrue(csv.contains("5/11/2026,\"Đầm ôm\",\"M\",2,120000"))
        assertTrue(csv.contains("8/11/2026,\"Đầm ôm\",\"M\",3,\"Chờ ghi tiền\""))
        assertTrue(csv.contains("Tổng đã trả,,,5,120000"))
        assertTrue(csv.contains("\r\n\r\nLoại hàng,Size,Người báo,Số lượng\r\n"))
        assertTrue(csv.contains("\"Đầm ôm\",\"M\",\"Hà\",5"))
    }

    @Test
    fun cleanNamePreservesVietnameseDiacriticsAndNormalizesNfcSpaces() {
        val nfdHa = Normalizer.normalize("  Hà   ", Normalizer.Form.NFD)
        val nfdHaDot = Normalizer.normalize("Hạ", Normalizer.Form.NFD)
        assertEquals("Hà", cleanName(nfdHa))
        assertNotEquals(cleanName(nfdHa), cleanName(nfdHaDot))
        assertEquals("Áo sơ mi", inferCategory("Áo sơ mi cổ tàu"))
        assertEquals("Đầm", inferCategory("Đầm xoè tay lỡ"))
        assertFalse(inferCategory("Khăn choàng").isBlank())
    }

    @Test
    fun monthSummaryCombinesDeliveredFeesAndEstimatedPricesWithoutDoubleCounting() {
        val clientBook = Book(
            receipts = listOf(Receipt(1, fifth, client = true)),
            lines = listOf(
                ReceiptLine(10, 1, "Đầm", "M", 5, 50_000, "", false),
                ReceiptLine(20, 1, "Áo kiểu", "S", 4, 40_000, "", false),
                ReceiptLine(30, 1, "Chân váy", "L", 3, 0, "", false),
            ),
            entries = listOf(
                WorkEntry(10, fifth, 2, ""),
                WorkEntry(20, fifth, 3, ""),
                WorkEntry(30, eighth, 2, ""),
            ),
            deliveries = listOf(
                Delivery(1, 10, eighth, 2, fee = 110_000),
            ),
        )
        val summary = clientBook.monthSummary(november, client = true)
        assertEquals(7L, summary.totalQuantity)
        assertEquals("110000", summary.deliveredFee.toString())
        assertEquals("120000", summary.estimatedFee.toString())
        assertEquals("230000", summary.totalAmount.toString())
        assertEquals(2L, summary.unpricedQuantity)
    }
}
