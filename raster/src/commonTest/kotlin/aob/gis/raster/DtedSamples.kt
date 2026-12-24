package aob.gis.raster

import kotlin.math.abs

/** A DTED file of one square degree. A height of null is unknown. */
internal fun dted(
    west: Int, south: Int, columns: Int = 121, rows: Int = 121, leaveOut: Set<Int> = emptySet(),
    twosComplement: Boolean = false, height: (column: Int, row: Int) -> Int?,
): ByteArray {
    fun angle(degrees: Int, letters: String) =
        abs(degrees).toString().padStart(3, '0') + "0000" + letters[if (degrees < 0) 1 else 0]
    fun four(number: Int) = number.toString().padStart(4, '0')
    val header = "UHL1" + angle(west, "EW") + angle(south, "NS") + four(36000 / (columns - 1)) +
        four(36000 / (rows - 1)) + "NA  U  " + " ".repeat(12) + four(columns) + four(rows)
    val bytes = ArrayList<Byte>()
    header.padEnd(80 + 648 + 2700).forEach { bytes += it.code.toByte() }
    fun short(value: Int) { bytes += (value shr 8).toByte(); bytes += value.toByte() }
    for (column in 0 until columns) {
        if (column in leaveOut) continue
        short(0xAA00); short(column); short(column); short(0)
        for (row in 0 until rows) {
            val value = height(column, row) ?: -32767
            short(if (value >= 0) value else if (twosComplement) value else -value or 0x8000)
        }
        short(0); short(0)
    }
    return bytes.toByteArray()
}

internal fun openDted(vararg files: ByteArray) =
    DtedSource(files.map { await { DtedFile.open(MemorySource(it)) } })
