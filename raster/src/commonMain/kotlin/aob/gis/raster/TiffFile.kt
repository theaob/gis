package aob.gis.raster

/** The pictures inside a TIFF or BigTIFF file, and how to get the pixels of a block of one. */
internal class TiffFile private constructor(private val source: ByteSource, val directories: List<Directory>) {

    /** One picture. A file often has the same one several times, each half as large as the last. */
    class Directory(private val tags: Map<Int, Tag>) {
        val width = int(256, 0)
        val height = int(257, 0)
        val isReduced = int(254, 0) and 1 != 0
        val isMask = int(254, 0) and 4 != 0
        val bits = int(258, 1)
        val compression = int(259, 1)
        val photometric = int(262, 1)
        val samples = int(277, 1)
        val predictor = int(317, 1)
        val isPlanar = int(284, 1) == 2
        private val isTiled = 322 in tags
        val blockWidth = if (isTiled) int(322, 0) else width
        val blockHeight = if (isTiled) int(323, 0) else minOf(int(278, height), height)
        val offsets = tags[if (isTiled) 324 else 273]?.numbers ?: DoubleArray(0)
        val byteCounts = tags[if (isTiled) 325 else 279]?.numbers ?: DoubleArray(0)
        val columns get() = (width + blockWidth - 1) / blockWidth
        val rows get() = (height + blockHeight - 1) / blockHeight
        val palette = tags[320]?.numbers
        val jpegTables = tags[347]?.bytes

        /** Position of the alpha sample, or -1. */
        private val extra = tags[338]?.numbers
        private val alphaExtra = extra?.indexOfFirst { it == 1.0 || it == 2.0 } ?: -1
        val alpha = if (alphaExtra < 0) -1 else samples - checkNotNull(extra).size + alphaExtra
        val isPremultiplied = alphaExtra >= 0 && checkNotNull(extra)[alphaExtra] == 1.0

        /** Strips at the bottom are short, tiles are always whole. */
        fun rowsInBlock(row: Int) = if (isTiled) blockHeight else minOf(blockHeight, height - row * blockHeight)

        fun numbers(tag: Int): DoubleArray? = tags[tag]?.numbers
        fun text(tag: Int): String? = tags[tag]?.bytes?.decodeToString()?.trimEnd('\u0000')
        fun int(tag: Int, default: Int) = tags[tag]?.numbers?.firstOrNull()?.toInt() ?: default

        /** Says what is wrong with the picture, or returns null if it can be shown. */
        fun problem(): String? {
            val isJpeg = compression == JPEG
            val blocks = columns.toLong() * rows * if (isPlanar) samples else 1
            return when {
                width <= 0 || height <= 0 || blockWidth <= 0 || blockHeight <= 0 -> "has no size"
                blockWidth.toLong() * blockHeight * samples > MAX_BLOCK_BYTES -> "is stored in pieces that are too large"
                offsets.size < blocks || byteCounts.size < blocks -> "has no complete list of its pieces"
                compression !in COMPRESSIONS -> "uses compression $compression"
                bits !in intArrayOf(1, 2, 4, 8) || (bits < 8 && samples > 1) -> "has $bits bits per colour"
                numbers(258)?.any { it.toInt() != bits } == true -> "has colours of different sizes"
                int(339, 1) != 1 -> "holds measurements, not colours"
                isJpeg && (isPlanar || samples != 1 && samples != 3) -> "is a JPEG with $samples separate colours"
                photometric == 6 && !isJpeg || photometric !in intArrayOf(0, 1, 2, 3, 6) -> "uses colour model $photometric"
                (photometric == 2 && samples < 3) -> "has too few colours"
                photometric == 3 && (palette == null || palette.size < 3 shl bits) -> "has no colour table"
                predictor != 1 && (predictor != 2 || bits != 8) -> "uses predictor $predictor"
                else -> null
            }
        }
    }

    class Tag(val numbers: DoubleArray, val bytes: ByteArray)

    /** The pixels of one block, premultiplied, row by row. A pixel with value [noData] is clear. */
    suspend fun readBlock(picture: Directory, column: Int, row: Int, noData: Int?): IntArray {
        val width = picture.blockWidth
        val height = picture.rowsInBlock(row)
        val block = row * picture.columns + column
        val pixels = IntArray(width * height)
        if (picture.compression == JPEG) {
            val data = read(picture, block) ?: return pixels
            val image = decodePixels(wholeJpeg(picture, data))
            for (y in 0 until minOf(height, image.height)) {
                image.pixels.copyInto(pixels, y * width, y * image.width, y * image.width + minOf(width, image.width))
            }
            return pixels
        }
        val samples = picture.samples
        val bytes = if (picture.isPlanar) {
            val all = ByteArray(width * height * samples)
            for (sample in 0 until samples) {
                val plane = readSamples(picture, block + sample * picture.columns * picture.rows, width, height, 1)
                    ?: return pixels
                for (i in plane.indices) all[i * samples + sample] = plane[i]
            }
            all
        } else {
            readSamples(picture, block, width, height, samples) ?: return pixels
        }
        for (i in pixels.indices) pixels[i] = color(picture, bytes, i * samples, noData)
        return pixels
    }

    /** One byte per sample. Returns null for a block that the file leaves out because it is empty. */
    private suspend fun readSamples(picture: Directory, block: Int, width: Int, height: Int, samples: Int): ByteArray? {
        val data = read(picture, block) ?: return null
        val rowBytes = (width * samples * picture.bits + 7) / 8
        val size = rowBytes * height
        val bytes = when (picture.compression) {
            1 -> data.copyOf(size)
            LZW -> Decompress.lzw(data, size)
            PACK_BITS -> Decompress.packBits(data, size)
            else -> Decompress.deflate(data, size)
        }
        if (picture.predictor == 2) {
            // Each value is the difference from the pixel on its left.
            for (y in 0 until height) for (i in y * rowBytes + samples until (y + 1) * rowBytes) {
                bytes[i] = (bytes[i] + bytes[i - samples]).toByte()
            }
        }
        if (picture.bits == 8) return bytes
        val unpacked = ByteArray(width * height)
        val mask = (1 shl picture.bits) - 1
        for (y in 0 until height) for (x in 0 until width) {
            val bit = x * picture.bits
            val byte = bytes[y * rowBytes + bit / 8].toInt()
            unpacked[y * width + x] = (byte ushr (8 - picture.bits - bit % 8) and mask).toByte()
        }
        return unpacked
    }

    private suspend fun read(picture: Directory, block: Int): ByteArray? {
        val size = picture.byteCounts[block]
        if (size == 0.0 || picture.offsets[block] == 0.0) return null
        if (size > MAX_BLOCK_BYTES) throw RasterException("The TIFF file is damaged")
        return source.read(picture.offsets[block].toLong(), size.toInt())
    }

    private fun color(picture: Directory, bytes: ByteArray, at: Int, noData: Int?): Int {
        fun sample(i: Int) = bytes[at + i].toInt() and 0xFF
        val colors = if (picture.photometric == 2) 3 else 1
        if (noData != null && (0 until colors).all { sample(it) == noData }) return 0
        val alpha = if (picture.alpha >= 0) sample(picture.alpha) else 255
        var red = sample(0)
        var green = red
        var blue = red
        when (picture.photometric) {
            0, 1 -> {
                val largest = (1 shl picture.bits) - 1
                val gray = red * 255 / largest
                red = if (picture.photometric == 0) 255 - gray else gray
                green = red
                blue = red
            }
            2 -> {
                green = sample(1)
                blue = sample(2)
            }
            3 -> {
                val palette = checkNotNull(picture.palette)
                val size = 1 shl picture.bits
                val index = red
                red = palette[index].toInt() shr 8
                green = palette[size + index].toInt() shr 8
                blue = palette[2 * size + index].toInt() shr 8
            }
        }
        if (alpha < 255 && !picture.isPremultiplied) {
            red = red * alpha / 255
            green = green * alpha / 255
            blue = blue * alpha / 255
        }
        return red or (green shl 8) or (blue shl 16) or (alpha shl 24)
    }

    companion object {
        private const val LZW = 5
        private const val JPEG = 7
        private const val PACK_BITS = 32773
        private val COMPRESSIONS = intArrayOf(1, LZW, JPEG, 8, 32946, PACK_BITS)
        private const val MAX_BLOCK_BYTES = 1L shl 29
        private const val MAX_TAG_BYTES = 1L shl 28
        private const val MAX_DIRECTORIES = 100

        suspend fun open(source: ByteSource): TiffFile {
            val notTiff = "This is not a TIFF file"
            if (source.size < 16) throw RasterException(notTiff)
            val start = source.read(0, 16)
            val little = when (start.decodeToString(0, 2)) {
                "II" -> true
                "MM" -> false
                else -> throw RasterException(notTiff)
            }
            val isBig = when (start.number(2, 2, little)) {
                42L -> false
                43L -> true
                else -> throw RasterException(notTiff)
            }
            var next = if (isBig) start.number(8, 8, little) else start.number(4, 4, little)
            val directories = ArrayList<Directory>()
            while (next != 0L && directories.size < MAX_DIRECTORIES) {
                val countSize = if (isBig) 8 else 2
                val count = source.read(next, countSize).number(0, countSize, little)
                if (count > 0xFFFF) throw RasterException("The TIFF file is damaged")
                val entrySize = if (isBig) 20 else 12
                val offsetSize = if (isBig) 8 else 4
                val entries = source.read(next + countSize, count.toInt() * entrySize + offsetSize)
                val tags = HashMap<Int, Tag>()
                for (i in 0 until count.toInt()) {
                    val at = i * entrySize
                    val type = entries.number(at + 2, 2, little).toInt()
                    val values = entries.number(at + 4, offsetSize, little)
                    val size = TYPE_SIZES.getOrElse(type) { 0 }
                    if (size == 0) continue
                    if (values < 0 || values > MAX_TAG_BYTES / size) throw RasterException("The TIFF file is damaged")
                    val length = (values * size).toInt()
                    // Short values stand in the entry itself, longer ones somewhere else.
                    val valueAt = at + 4 + offsetSize
                    val bytes = if (length <= offsetSize) {
                        entries.copyOfRange(valueAt, valueAt + length)
                    } else {
                        source.read(entries.number(valueAt, offsetSize, little), length)
                    }
                    val numbers = DoubleArray(if (type == ASCII) 0 else values.toInt()) {
                        if (type == DOUBLE) Double.fromBits(bytes.number(it * 8, 8, little))
                        else bytes.number(it * size, size, little).toDouble()
                    }
                    tags[entries.number(at, 2, little).toInt()] = Tag(numbers, bytes)
                }
                directories += Directory(tags)
                next = entries.number(count.toInt() * entrySize, offsetSize, little)
            }
            if (directories.isEmpty()) throw RasterException("The TIFF file holds no picture")
            return TiffFile(source, directories)
        }

        private const val ASCII = 2
        private const val DOUBLE = 12

        /** Bytes per value by type number. Types that no needed tag uses are 0. */
        private val TYPE_SIZES = intArrayOf(0, 1, 1, 2, 4, 0, 1, 1, 2, 4, 0, 0, 8, 4, 0, 0, 8, 8, 8)

        private fun ByteArray.number(at: Int, length: Int, little: Boolean): Long {
            var value = 0L
            for (i in 0 until length) {
                value = (value shl 8) or (this[at + if (little) length - 1 - i else i].toLong() and 0xFF)
            }
            return value
        }

        /**
         * JPEG blocks share their tables, which are stored once. A marker says whether the colours
         * are RGB, because decoders would otherwise have to guess.
         */
        private fun wholeJpeg(picture: Directory, data: ByteArray): ByteArray {
            val start = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
            val marker = if (picture.samples != 3) {
                ByteArray(0)
            } else {
                byteArrayOf(0xFF.toByte(), 0xEE.toByte(), 0, 14) + "Adobe".encodeToByteArray() +
                    byteArrayOf(0, 100, 0, 0, 0, 0, if (picture.photometric == 6) 1 else 0)
            }
            val tables = picture.jpegTables?.let { if (it.size > 4) it.copyOfRange(2, it.size - 2) else null } ?: ByteArray(0)
            return start + marker + tables + data.copyOfRange(2, data.size)
        }
    }
}
