package com.example.vaultkeeper

/** One line of the CSV, already split into the parts the app stores. */
class CsvRow(
    val name: String,
    val loginName: String,
    val password: String,
    /** The "key:value" cells, in order. */
    val notes: List<Pair<String, String>>,
    /** The last cell. */
    val paragraph: String,
)

class CsvParseResult(
    val rows: List<CsvRow>,
    /** Lines ignored because the name cell was empty. */
    val skippedNoName: Int,
)

/**
 * Reads CSV in this layout:
 *
 *     name, login name, password, key:value, key:value, ..., notes
 *
 * - The first three cells are the name, the login name and the password.
 * - Any number of key:value cells follow (none is fine). Only the first ':' splits a cell,
 *   so a value may itself contain ':'.
 * - The LAST cell is the paragraph notes. With only three cells there are no notes.
 * - A header row (name, login name, password, ...) is skipped if present.
 * - Cells may be wrapped in double quotes, which lets them contain commas, quotes ("" is one
 *   quote) and line breaks. Spaces after the commas are fine.
 */
object Csv {

    fun parse(text: String): CsvParseResult {
        val rows = ArrayList<CsvRow>()
        var skipped = 0

        parseRecords(text).forEachIndexed { index, record ->
            val cells = record.map { it.trim() }
            if (index == 0 && looksLikeHeader(cells)) return@forEachIndexed

            val name = cells.getOrElse(0) { "" }
            if (name.isEmpty()) {
                skipped++
                return@forEachIndexed
            }

            val tail = if (cells.size > 3) cells.subList(3, cells.size) else emptyList()
            val paragraph = if (tail.isNotEmpty()) tail.last() else ""
            val pairCells = if (tail.size > 1) tail.subList(0, tail.size - 1) else emptyList()

            val notes = pairCells
                .filter { it.isNotEmpty() }
                .map { cell ->
                    val colon = cell.indexOf(':')
                    if (colon < 0) cell to "" else cell.substring(0, colon).trim() to cell.substring(colon + 1).trim()
                }

            rows.add(CsvRow(name, cells.getOrElse(1) { "" }, cells.getOrElse(2) { "" }, notes, paragraph))
        }
        return CsvParseResult(rows, skipped)
    }

    private fun looksLikeHeader(cells: List<String>): Boolean =
        cells.size >= 3 && cells[0].equals("name", ignoreCase = true) && cells[2].equals("password", ignoreCase = true)

    /** Splits CSV text into lines of cells (RFC 4180 style, plus tolerance for spaces before a quote). */
    fun parseRecords(input: String): List<List<String>> {
        val text = input.removePrefix("﻿")
        val records = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
        }

        fun endRow() {
            endField()
            // Ignore blank lines.
            if (!(row.size == 1 && row[0].isBlank())) records.add(row)
            row = ArrayList()
        }

        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> if (field.isBlank()) {
                        field.setLength(0) // drop spaces written before the opening quote
                        inQuotes = true
                    } else {
                        field.append(ch)
                    }
                    ',' -> endField()
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        endRow()
                    }
                    '\n' -> endRow()
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return records
    }
}
