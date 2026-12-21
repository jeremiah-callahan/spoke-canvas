package io.github.jeremiahcallahan.spokecanvas.imaging

/**
 * Pure-JVM GIF87a/GIF89a decoder with strict size, dimension, and frame-count limits (GEMINI.md §5 & §9).
 */
object GifDecoder {
    const val MAX_GIF_BYTES: Int = 1_048_576 // 1 MB (matches Constants.MAX_GIF_FILE_SIZE)
    const val MAX_FRAMES: Int = 60
    const val MAX_DIMENSION: Int = 2048
    private const val DEFAULT_DELAY_MS: Int = 100

    fun decode(bytes: ByteArray, maxFrames: Int = MAX_FRAMES): ImagingResult<DecodedMedia> {
        if (bytes.size > MAX_GIF_BYTES) {
            return ImagingResult.Failure(ImagingError.FileTooLarge(bytes.size, MAX_GIF_BYTES))
        }
        if (bytes.size < 13) {
            return ImagingResult.Failure(ImagingError.InvalidGif("Missing GIF87a/GIF89a header"))
        }
        val header = bytes.copyOfRange(0, 6).decodeToString()
        if (header != "GIF87a" && header != "GIF89a") {
            return ImagingResult.Failure(ImagingError.InvalidGif("Missing GIF87a/GIF89a header"))
        }

        val reader = ByteCursor(bytes, 6)
        val screenW = reader.readU16Le()
        val screenH = reader.readU16Le()
        if (screenW !in 1..MAX_DIMENSION || screenH !in 1..MAX_DIMENSION) {
            return ImagingResult.Failure(ImagingError.InvalidDimensions(screenW, screenH))
        }
        val packed = reader.readU8()
        reader.skip(2) // bgColorIndex, pixelAspectRatio

        val hasGlobalTable = (packed and 0x80) != 0
        val globalTableSize = 1 shl ((packed and 0x07) + 1)
        val globalPalette = if (hasGlobalTable) reader.readColorTable(globalTableSize) else IntArray(0)

        val canvas = IntArray(screenW * screenH) { 0xFF000000.toInt() }
        val frames = mutableListOf<TimedFrame>()

        var delayMs = DEFAULT_DELAY_MS
        var transparentIndex: Int? = null
        var disposalMethod = 0

        while (reader.hasMore()) {
            when (val blockId = reader.readU8()) {
                0x3B -> break // GIF Trailer
                0x21 -> { // Extension
                    if (!reader.hasMore()) break
                    val label = reader.readU8()
                    if (label == 0xF9) { // Graphic Control Extension
                        val blockSize = reader.readU8()
                        if (blockSize >= 4 && reader.remaining() >= blockSize) {
                            val gcePacked = reader.readU8()
                            disposalMethod = (gcePacked ushr 2) and 0x07
                            val hasTransparency = (gcePacked and 0x01) != 0
                            val delayCs = reader.readU16Le()
                            val transIdx = reader.readU8()
                            delayMs = if (delayCs > 0) delayCs * 10 else DEFAULT_DELAY_MS
                            transparentIndex = if (hasTransparency) transIdx else null
                            if (blockSize > 4) reader.skip(blockSize - 4)
                            reader.skipSubBlocks()
                        } else {
                            reader.skipSubBlocks()
                        }
                    } else {
                        reader.skipSubBlocks()
                    }
                }
                0x2C -> { // Image Descriptor
                    if (frames.size >= maxFrames) {
                        return ImagingResult.Failure(ImagingError.TooManyFrames(frames.size + 1, maxFrames))
                    }
                    if (reader.remaining() < 9) {
                        return ImagingResult.Failure(ImagingError.InvalidGif("Truncated image descriptor"))
                    }
                    val left = reader.readU16Le()
                    val top = reader.readU16Le()
                    val imgW = reader.readU16Le()
                    val imgH = reader.readU16Le()
                    val imgPacked = reader.readU8()
                    val hasLocalTable = (imgPacked and 0x80) != 0
                    val interlaced = (imgPacked and 0x40) != 0
                    val localTableSize = 1 shl ((imgPacked and 0x07) + 1)
                    val palette = if (hasLocalTable) reader.readColorTable(localTableSize) else globalPalette
                    if (palette.isEmpty()) {
                        return ImagingResult.Failure(ImagingError.InvalidGif("Missing color table"))
                    }
                    if (!reader.hasMore()) {
                        return ImagingResult.Failure(ImagingError.InvalidGif("Missing LZW min code size"))
                    }
                    val minCodeSize = reader.readU8()
                    val lzwData = reader.readSubBlocks()
                    val indices = decodeLzw(lzwData, minCodeSize, imgW * imgH)
                        ?: return ImagingResult.Failure(ImagingError.InvalidGif("Invalid LZW image stream"))

                    val previousCanvas = if (disposalMethod == 3) canvas.copyOf() else null
                    blitFrame(
                        canvas = canvas,
                        canvasW = screenW,
                        canvasH = screenH,
                        indices = indices,
                        palette = palette,
                        left = left,
                        top = top,
                        imgW = imgW,
                        imgH = imgH,
                        interlaced = interlaced,
                        transparentIndex = transparentIndex,
                    )

                    val frameImg = (RgbaImage.create(screenW, screenH, canvas.copyOf()) as ImagingResult.Success).value
                    frames.add(TimedFrame(image = frameImg, delayMs = delayMs))

                    when (disposalMethod) {
                        2 -> clearRect(canvas, screenW, screenH, left, top, imgW, imgH)
                        3 -> previousCanvas?.copyInto(canvas)
                    }
                    delayMs = DEFAULT_DELAY_MS
                    transparentIndex = null
                    disposalMethod = 0
                }
                0x00 -> continue
                else -> break
            }
        }

        if (frames.isEmpty()) {
            return ImagingResult.Failure(ImagingError.InvalidGif("GIF contains no image frames"))
        }
        return ImagingResult.Success(DecodedMedia(frames = frames, isAnimated = frames.size > 1))
    }

    private fun blitFrame(
        canvas: IntArray,
        canvasW: Int,
        canvasH: Int,
        indices: ByteArray,
        palette: IntArray,
        left: Int,
        top: Int,
        imgW: Int,
        imgH: Int,
        interlaced: Boolean,
        transparentIndex: Int?,
    ) {
        val passStarts = intArrayOf(0, 4, 2, 1)
        val passSteps = intArrayOf(8, 8, 4, 2)
        var pass = 0
        var destRow = 0

        for (srcRow in 0 until imgH) {
            val targetY = top + if (interlaced) {
                while (destRow >= imgH && pass < 3) {
                    pass++
                    destRow = passStarts[pass]
                }
                val current = destRow
                destRow += passSteps[pass]
                current
            } else {
                srcRow
            }
            if (targetY !in 0 until canvasH) continue

            for (srcCol in 0 until imgW) {
                val targetX = left + srcCol
                if (targetX !in 0 until canvasW) continue
                val colorIdx = indices[srcRow * imgW + srcCol].toInt() and 0xFF
                if (colorIdx == transparentIndex) continue
                if (colorIdx < palette.size) {
                    canvas[targetY * canvasW + targetX] = palette[colorIdx]
                }
            }
        }
    }

    private fun clearRect(canvas: IntArray, canvasW: Int, canvasH: Int, left: Int, top: Int, w: Int, h: Int) {
        for (y in top until minOf(top + h, canvasH)) {
            for (x in left until minOf(left + w, canvasW)) {
                canvas[y * canvasW + x] = 0xFF000000.toInt()
            }
        }
    }

    private fun decodeLzw(data: ByteArray, minCodeSize: Int, pixelCount: Int): ByteArray? {
        if (minCodeSize !in 2..11) return null
        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        val maxStack = 4096

        val prefix = IntArray(maxStack)
        val suffix = ByteArray(maxStack)
        val pixelStack = ByteArray(maxStack)
        val out = ByteArray(pixelCount)

        for (i in 0 until clearCode) {
            suffix[i] = i.toByte()
        }

        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        var available = clearCode + 2
        var oldCode = -1
        var first = 0

        var bitBuf = 0
        var bitsInBuf = 0
        var bytePos = 0
        var outPos = 0
        var top = 0

        while (outPos < pixelCount) {
            if (top == 0) {
                while (bitsInBuf < codeSize) {
                    if (bytePos >= data.size) break
                    bitBuf = bitBuf or ((data[bytePos++].toInt() and 0xFF) shl bitsInBuf)
                    bitsInBuf += 8
                }
                if (bitsInBuf < codeSize) break
                var code = bitBuf and codeMask
                bitBuf = bitBuf ushr codeSize
                bitsInBuf -= codeSize

                if (code == clearCode) {
                    codeSize = minCodeSize + 1
                    codeMask = (1 shl codeSize) - 1
                    available = clearCode + 2
                    oldCode = -1
                    continue
                }
                if (code == eoiCode) break

                if (oldCode == -1) {
                    if (code >= clearCode) return null
                    pixelStack[top++] = suffix[code]
                    oldCode = code
                    first = code
                    continue
                }

                val inCode = code
                if (code >= available) {
                    if (code > available) return null
                    pixelStack[top++] = first.toByte()
                    code = oldCode
                }
                while (code >= clearCode) {
                    if (top >= maxStack) return null
                    pixelStack[top++] = suffix[code]
                    code = prefix[code]
                }
                first = suffix[code].toInt() and 0xFF
                if (top >= maxStack) return null
                pixelStack[top++] = first.toByte()

                if (available < maxStack) {
                    prefix[available] = oldCode
                    suffix[available] = first.toByte()
                    available++
                    if ((available and codeMask) == 0 && available < maxStack) {
                        codeSize++
                        codeMask = (1 shl codeSize) - 1
                    }
                }
                oldCode = inCode
            }
            out[outPos++] = pixelStack[--top]
        }
        return out
    }

    private class ByteCursor(private val data: ByteArray, private var pos: Int = 0) {
        fun hasMore(): Boolean = pos < data.size
        fun remaining(): Int = (data.size - pos).coerceAtLeast(0)
        fun readU8(): Int = data[pos++].toInt() and 0xFF
        fun readU16Le(): Int {
            val lo = readU8()
            val hi = readU8()
            return lo or (hi shl 8)
        }

        fun skip(count: Int) {
            pos = (pos + count).coerceAtMost(data.size)
        }

        fun readColorTable(count: Int): IntArray {
            val table = IntArray(count)
            for (i in 0 until count) {
                if (remaining() < 3) break
                val r = readU8()
                val g = readU8()
                val b = readU8()
                table[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            return table
        }

        fun skipSubBlocks() {
            while (hasMore()) {
                val len = readU8()
                if (len == 0) break
                skip(len)
            }
        }

        fun readSubBlocks(): ByteArray {
            val chunks = mutableListOf<ByteArray>()
            var total = 0
            while (hasMore()) {
                val len = readU8()
                if (len == 0) break
                val actual = minOf(len, remaining())
                chunks.add(data.copyOfRange(pos, pos + actual))
                pos += actual
                total += actual
            }
            val result = ByteArray(total)
            var dst = 0
            for (c in chunks) {
                c.copyInto(result, dst)
                dst += c.size
            }
            return result
        }
    }
}
