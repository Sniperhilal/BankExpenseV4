package com.example.bankexpense.excel

import android.util.Xml
import com.example.bankexpense.data.TransactionItem
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.ZipInputStream

object XlsxReader {

    fun readTransactions(input: InputStream): List<TransactionItem> {
        var sharedStrings = emptyList<String>()
        var sheetXml: String? = null

        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (name == "xl/sharedStrings.xml") {
                    sharedStrings = parseSharedStrings(zis)
                } else if (name == "xl/worksheets/sheet1.xml") {
                    sheetXml = zis.readBytes().toString(Charsets.UTF_8)
                }
                entry = zis.nextEntry
            }
        }

        val xml = sheetXml ?: return emptyList()
        val rows = parseSheet(xml, sharedStrings)
        if (rows.size <= 1) return emptyList()

        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val result = mutableListOf<TransactionItem>()

        for (r in 1 until rows.size) {
            val row = rows[r]
            if (row.size < 4) continue

            fun cell(idx: Int): String = row.getOrNull(idx)?.trim() ?: ""

            val ts = try {
                dateFormat.parse(cell(0))?.time ?: continue
            } catch (_: Exception) { continue }

            val bank = cell(1)
            val cardCol = cell(2)
            val amount = cell(3).replace(",", "").toDoubleOrNull() ?: continue
            val currency = cell(4).ifBlank { "EGP" }
            val merchant = cell(5)
            val isOnline = cell(6).equals("نعم", true) || cell(6).equals("true", true)
            val isEntertainment = cell(7).equals("نعم", true) || cell(7).equals("true", true)
            val mainCat = cell(8)
            val subCat = cell(9)
            val bal = cell(10).replace(",", "").toDoubleOrNull()

            val lowerCard = cardCol.lowercase()
            val isIpn = lowerCard.contains("ipn")
            val isCash = lowerCard.contains("cash")
            val isCredit = lowerCard.contains("credit")
            val cardType = when {
                isIpn -> "IPN TRANSFER"
                isCash -> "Cash"
                isCredit -> "Credit Card"
                lowerCard.contains("debit") -> "Debit Card"
                else -> cardCol.ifBlank { "IPN TRANSFER" }
            }
            val cardNumber = Regex("""(\*{2,}\d{4})""").find(cardCol)?.value ?: ""

            result.add(
                TransactionItem(
                    id = System.nanoTime() + r,
                    bankName = bank,
                    cardType = cardType,
                    cardNumber = cardNumber,
                    isCredit = isCredit,
                    amount = amount,
                    currency = currency,
                    merchant = merchant,
                    isOnline = isOnline,
                    isEntertainment = isEntertainment,
                    mainCategory = mainCat,
                    subCategory = subCat,
                    availableBalance = bal,
                    smsBody = "",
                    timestamp = ts,
                    isManual = isCash
                )
            )
        }
        return result
    }

    private fun parseSharedStrings(input: InputStream): List<String> {
        val result = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(input, "UTF-8")
        var event = parser.eventType
        var inT = false
        val sb = StringBuilder()
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (parser.name == "si") sb.setLength(0)
                    if (parser.name == "t") inT = true
                }
                XmlPullParser.TEXT -> if (inT) sb.append(parser.text ?: "")
                XmlPullParser.END_TAG -> {
                    if (parser.name == "t") inT = false
                    if (parser.name == "si") result.add(sb.toString())
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun parseSheet(xml: String, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setInput(xml.reader())
        var event = parser.eventType
        var currentRow = mutableListOf<String>()
        var cellCol = 0
        var cellType = ""
        var inValue = false
        var inInlineT = false
        val cellBuilder = StringBuilder()

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "row" -> {
                            currentRow = mutableListOf()
                            cellCol = 0
                        }
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r") ?: ""
                            cellCol = colIndex(ref)
                            cellType = parser.getAttributeValue(null, "t") ?: ""
                            cellBuilder.setLength(0)
                        }
                        "v" -> inValue = true
                        "t" -> inInlineT = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineT) cellBuilder.append(parser.text ?: "")
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "v" -> inValue = false
                        "t" -> inInlineT = false
                        "c" -> {
                            val raw = cellBuilder.toString()
                            val value = if (cellType == "s") {
                                sharedStrings.getOrNull(raw.toIntOrNull() ?: -1) ?: ""
                            } else raw
                            while (currentRow.size <= cellCol) currentRow.add("")
                            currentRow[cellCol] = value
                        }
                        "row" -> rows.add(currentRow)
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun colIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') col = col * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') col = col * 26 + (ch - 'a' + 1)
            else break
        }
        return (col - 1).coerceAtLeast(0)
    }
}