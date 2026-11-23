package com.dspro.android.data.notes

internal enum class AttachmentWidthPreset(val percent: Int) {
    SMALL(50),
    MEDIUM(75),
    FULL(100),
    ;

    companion object {
        fun nearest(percent: Int): AttachmentWidthPreset = when {
            percent <= 62 -> SMALL
            percent <= 87 -> MEDIUM
            else -> FULL
        }

        fun cycle(percent: Int): AttachmentWidthPreset = when (nearest(percent)) {
            SMALL -> MEDIUM
            MEDIUM -> FULL
            FULL -> SMALL
        }
    }
}

internal enum class AttachmentAlignment(val token: String) {
    LEFT("left"),
    CENTER("center"),
    RIGHT("right"),
    ;

    companion object {
        fun parse(raw: String?): AttachmentAlignment = entries.firstOrNull { it.token == raw } ?: LEFT

        fun cycle(current: AttachmentAlignment): AttachmentAlignment = when (current) {
            LEFT -> CENTER
            CENTER -> RIGHT
            RIGHT -> LEFT
        }
    }
}

internal sealed interface NoteBodyBlock {
    val start: Int
    val end: Int

    data class Text(override val start: Int, override val end: Int) : NoteBodyBlock
    data class Attachment(val reference: NoteAttachmentReference) : NoteBodyBlock {
        override val start = reference.start
        override val end = reference.end
    }

    data class ImageGallery(val references: List<NoteAttachmentReference>) : NoteBodyBlock {
        override val start = references.first().start
        override val end = references.last().end
    }
}

internal object NoteAttachmentBlockParser {
    private fun gapIsImageOnly(gap: String): Boolean = gap.isEmpty() || gap.all { it == '\n' || it.isWhitespace() }

    fun parse(source: String): List<NoteBodyBlock> {
        val refs = NoteAttachmentMarkdown.references(source)
        if (refs.isEmpty()) return listOf(NoteBodyBlock.Text(0, source.length))
        val blocks = mutableListOf<NoteBodyBlock>()
        var cursor = 0
        var pendingImages = mutableListOf<NoteAttachmentReference>()

        fun flushImages(upTo: Int) {
            if (pendingImages.isEmpty()) return
            when {
                pendingImages.size >= 2 -> blocks += NoteBodyBlock.ImageGallery(pendingImages.toList())
                else -> blocks += NoteBodyBlock.Attachment(pendingImages.single())
            }
            pendingImages = mutableListOf()
        }

        for (ref in refs) {
            val gap = source.substring(cursor, ref.start)
            if (gap.isNotBlank()) {
                flushImages(ref.start)
                blocks += NoteBodyBlock.Text(cursor, ref.start)
            } else if (!gapIsImageOnly(gap) && pendingImages.isNotEmpty()) {
                flushImages(ref.start)
            }
            if (ref.image) pendingImages += ref
            else {
                flushImages(ref.start)
                blocks += NoteBodyBlock.Attachment(ref)
            }
            cursor = ref.end
        }
        flushImages(source.length)
        if (cursor < source.length) {
            val tail = source.substring(cursor)
            if (tail.isNotBlank()) blocks += NoteBodyBlock.Text(cursor, source.length)
        }
        if (blocks.isEmpty()) blocks += NoteBodyBlock.Text(0, source.length)
        return blocks
    }

    fun rebuild(source: String, blocks: List<NoteBodyBlock>): String = buildString {
        for (block in blocks) {
            when (block) {
                is NoteBodyBlock.Text -> append(source, block.start, block.end)
                is NoteBodyBlock.Attachment -> append(source, block.reference.start, block.reference.end)
                is NoteBodyBlock.ImageGallery -> block.references.forEachIndexed { index, ref ->
                    if (index > 0) append('\n')
                    append(source, ref.start, ref.end)
                }
            }
        }
    }

    fun blockAt(blocks: List<NoteBodyBlock>, offset: Int): Int =
        blocks.indexOfFirst { offset in it.start until it.end }

    fun moveBlock(source: String, offset: Int, up: Boolean): String? {
        val blocks = parse(source).toMutableList()
        val index = blockAt(blocks, offset).takeIf { it >= 0 } ?: return null
        val swapWith = if (up) index - 1 else index + 1
        if (swapWith !in blocks.indices) return null
        val current = blocks[index]
        val neighbor = blocks[swapWith]
        if (current is NoteBodyBlock.Text && neighbor is NoteBodyBlock.Text) return null
        blocks[index] = neighbor
        blocks[swapWith] = current
        return normalizeSpacing(rebuild(source, blocks))
    }

    fun removeBlock(source: String, offset: Int): String? {
        val blocks = parse(source).toMutableList()
        val index = blockAt(blocks, offset).takeIf { it >= 0 } ?: return null
        blocks.removeAt(index)
        if (blocks.isEmpty()) return ""
        return normalizeSpacing(rebuild(source, blocks))
    }

    private fun normalizeSpacing(text: String): String =
        text.replace(Regex("\n{3,}"), "\n\n").trimEnd()
}

internal object AttachmentImageLayout {
  enum class ScaleMode { FIT, CROP_TOP }

  data class Measure(val width: Float, val height: Float, val mode: ScaleMode)

  data class ImageDrawGeometry(
      val dstWidth: Float,
      val dstHeight: Float,
      val srcLeft: Int,
      val srcTop: Int,
      val srcWidth: Int,
      val srcHeight: Int,
      val mode: ScaleMode,
  ) {
      fun aspectDelta(): Float {
          if (srcHeight <= 0 || dstHeight <= 0f || srcWidth <= 0 || dstWidth <= 0f) return Float.MAX_VALUE
          val srcAspect = srcWidth.toFloat() / srcHeight
          val dstAspect = dstWidth / dstHeight
          return kotlin.math.abs(srcAspect - dstAspect)
      }
  }

  /**
   * When [cropLongOnBitmap] is false the decoded bitmap (often a top crop) is drawn with FIT geometry
   * so width/height use the bitmap pixels instead of full logical dimensions.
   */
  fun scaledMaxPreviewHeightPx(baseMaxPx: Float, widthFraction: Float): Float =
      baseMaxPx * widthFraction.coerceIn(0.2f, 1f)

  enum class UnifiedImagePreviewMode {
      TILED_FULL_WIDTH,
      ZOOMABLE,
  }

  fun unifiedPreviewMode(probe: com.dspro.android.ui.LongImageProbe?): UnifiedImagePreviewMode {
      if (probe != null && com.dspro.android.ui.LongImageTilePlanner.prefersTiledFullscreenPreview(probe)) {
          return UnifiedImagePreviewMode.TILED_FULL_WIDTH
      }
      return UnifiedImagePreviewMode.ZOOMABLE
  }

  fun computeImageDrawGeometry(
      bitmapWidth: Int,
      bitmapHeight: Int,
      containerWidthPx: Float,
      horizontalPaddingPx: Float,
      widthFraction: Float,
      maxPreviewHeightPx: Float,
      isLongImage: Boolean,
      cropLongOnBitmap: Boolean = true,
  ): ImageDrawGeometry {
      require(bitmapWidth > 0 && bitmapHeight > 0) {
          "bitmapWidth and bitmapHeight must be positive"
      }
      val widthPercent = (widthFraction.coerceIn(0.2f, 1f) * 100f).toInt()
      val effectiveMaxHeight = scaledMaxPreviewHeightPx(maxPreviewHeightPx, widthFraction)
      val measure = layout(
          containerWidthPx,
          horizontalPaddingPx,
          widthPercent,
          bitmapWidth,
          bitmapHeight,
          longImage = isLongImage && cropLongOnBitmap,
          effectiveMaxHeight,
      )
      return when (measure.mode) {
          ScaleMode.CROP_TOP -> {
              val srcHeight = minOf(
                  bitmapHeight,
                  maxOf(1, (bitmapWidth * (measure.height / measure.width)).toInt()),
              )
              ImageDrawGeometry(
                  dstWidth = measure.width,
                  dstHeight = measure.height,
                  srcLeft = 0,
                  srcTop = 0,
                  srcWidth = bitmapWidth,
                  srcHeight = srcHeight,
                  mode = ScaleMode.CROP_TOP,
              )
          }
          ScaleMode.FIT -> ImageDrawGeometry(
              dstWidth = measure.width,
              dstHeight = measure.height,
              srcLeft = 0,
              srcTop = 0,
              srcWidth = bitmapWidth,
              srcHeight = bitmapHeight,
              mode = ScaleMode.FIT,
          )
      }
  }

  fun layout(
      containerWidthPx: Float,
      horizontalPaddingPx: Float,
      widthPercent: Int,
      imageWidth: Int,
      imageHeight: Int,
      longImage: Boolean,
      maxPreviewHeightPx: Float,
  ): Measure {
    val inner = (containerWidthPx - horizontalPaddingPx * 2).coerceAtLeast(1f)
    val targetWidth = inner * widthPercent.coerceIn(20, 100) / 100f
    val aspect = imageWidth.toFloat() / imageHeight.coerceAtLeast(1)
    if (longImage) {
      val naturalHeight = targetWidth / aspect
      val height = minOf(naturalHeight, maxPreviewHeightPx)
      return Measure(targetWidth, height, ScaleMode.CROP_TOP)
    }
    var width = targetWidth
    var height = width / aspect
    if (height > maxPreviewHeightPx) {
      height = maxPreviewHeightPx
      width = height * aspect
    }
    return Measure(width, height, ScaleMode.FIT)
  }

  fun horizontalInset(
      innerWidth: Float,
      imageWidth: Float,
      alignment: AttachmentAlignment,
      paddingPx: Float,
      fullWidth: Boolean,
  ): Float = horizontalInsetBias(
      innerWidth,
      imageWidth,
      ImageLayoutMath.alignmentToBias(alignment),
      paddingPx,
      fullWidth,
  )

  fun horizontalInsetBias(
      innerWidth: Float,
      imageWidth: Float,
      horizontalBias: Float,
      paddingPx: Float,
      fullWidth: Boolean,
  ): Float {
    if (fullWidth || imageWidth >= innerWidth - 1f) return paddingPx
    val slack = (innerWidth - imageWidth).coerceAtLeast(0f)
    return paddingPx + slack * horizontalBias.coerceIn(0f, 1f)
  }

  fun displayAspect(measure: Measure): Float = measure.width / measure.height.coerceAtLeast(1f)

  fun sourceAspect(imageWidth: Int, imageHeight: Int): Float =
      imageWidth.toFloat() / imageHeight.coerceAtLeast(1)
}

internal object AttachmentReferenceIndex {
  private val marker = Regex("""attachment:([A-Za-z0-9-]+)""")

  fun countsInText(text: String, into: MutableMap<String, Int> = mutableMapOf()): Map<String, Int> {
    marker.findAll(text).forEach { match ->
      val id = match.groupValues[1]
      into[id] = into.getOrDefault(id, 0) + 1
    }
    return into
  }

  fun noteAttachmentIdCounts(database: NotesDatabase): Map<String, Int> = buildMap {
    val db = database.openHelper.readableDatabase
    db.query("SELECT content FROM notes").use { cursor ->
      while (cursor.moveToNext()) countsInText(cursor.getString(0), this)
    }
    db.query("SELECT content FROM note_revisions").use { cursor ->
      while (cursor.moveToNext()) countsInText(cursor.getString(0), this)
    }
  }
}