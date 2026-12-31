package com.songi.parentapp

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * 📄 영단어 시험지 A4 PDF (Android 네이티브 `android.graphics.pdf.PdfDocument`)
 *
 *  - 1쪽: 시험지 — 제목(`영단어 시험지 · 이름 (학년)`), 날짜/기간/이름/점수 칸, 1~10번 문제
 *         (모든 문항 `[한글 해석]` · 주관식은 `(첫 글자, 글자 수)` 힌트 · 워드뱅크 없음)
 *  - 2쪽: 정답 및 변형 해설표 — 정답 · 뜻 · 품사 · 어형 변형 해설 · 예문
 *  - 저장: Android 10+ `MediaStore` Downloads / 그 아래는 앱 전용 Downloads 폴더
 *  - 공유: `FileProvider` URI + `ACTION_SEND`(application/pdf) · 인쇄: `PrintManager`
 */
object ExamPdf {

    /** A4 세로 (포인트, 1/72인치 = 595 × 842) */
    const val PAGE_W = 595
    const val PAGE_H = 842
    private const val MARGIN = 40f
    private const val BOTTOM_LIMIT = PAGE_H - 34f
    private const val AUTHORITY_SUFFIX = ".fileprovider"
    private const val CACHE_DIR = "exam"

    private const val C_TEXT = 0xFF111827.toInt()
    private const val C_SUB = 0xFF374151.toInt()
    private const val C_MUTED = 0xFF6B7280.toInt()
    private const val C_LINE = 0xFF9CA3AF.toInt()
    private const val C_GREEN = 0xFF15803D.toInt()
    private const val C_SOFT_LINE = 0xFFD1D5DB.toInt()

    private val SCALES = floatArrayOf(1.0f, 0.95f, 0.9f, 0.86f, 0.82f, 0.78f, 0.74f, 0.7f, 0.66f)

    /* ─────────────────────────── PDF 만들기 ─────────────────────────── */

    /** 시험지 한 장(2쪽)을 PDF 바이트로 만든다 */
    fun build(paper: ExamPaper): ByteArray {
        val doc = PdfDocument()
        try {
            val probe = Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))

            // 1쪽 — 시험지: 내용이 A4 한 쪽에 들어오는 가장 큰 글자 배율을 고른다
            var s1 = SCALES.last()
            for (s in SCALES) {
                if (drawExamPage(probe, paper, s) <= BOTTOM_LIMIT) {
                    s1 = s
                    break
                }
            }
            val p1 = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create())
            drawExamPage(p1.canvas, paper, s1)
            drawFooter(p1.canvas, 1)
            doc.finishPage(p1)

            // 2쪽 — 정답 및 변형 해설표
            var s2 = SCALES.last()
            for (s in SCALES) {
                if (drawAnswerPage(probe, paper, s) <= BOTTOM_LIMIT) {
                    s2 = s
                    break
                }
            }
            val p2 = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 2).create())
            drawAnswerPage(p2.canvas, paper, s2)
            drawFooter(p2.canvas, 2)
            doc.finishPage(p2)

            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }

    private fun paint(size: Float, bold: Boolean, color: Int): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
            this.color = color
        }

    private fun linePaint(color: Int, width: Float = 0.6f): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = width
            style = Paint.Style.STROKE
        }

    /** 글자 폭에 맞춰 줄바꿈 (단어 경계 우선 · 너무 긴 낱말은 글자 단위) */
    private fun wrapText(text: String, p: Paint, maxW: Float): List<String> {
        val out = ArrayList<String>()
        val max = Math.max(8f, maxW)
        for (para in text.split("\n")) {
            if (para.isEmpty()) {
                out.add("")
                continue
            }
            var line = ""
            for (word in para.split(" ")) {
                if (word.isEmpty()) continue
                val trial = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(trial) <= max) {
                    line = trial
                    continue
                }
                if (line.isNotEmpty()) {
                    out.add(line)
                }
                if (p.measureText(word) <= max) {
                    line = word
                } else {
                    var chunk = ""
                    for (ch in word) {
                        if (chunk.isNotEmpty() && p.measureText(chunk + ch) > max) {
                            out.add(chunk)
                            chunk = ""
                        }
                        chunk += ch
                    }
                    line = chunk
                }
            }
            out.add(line)
        }
        return out
    }

    /** 줄바꿈해 그린다. 반환값 = 마지막 줄의 baseline y (다음 줄은 y + lineH) */
    private fun drawWrapped(c: Canvas, text: String, p: Paint, x: Float, y: Float, maxW: Float, lineH: Float): Float {
        var yy = y
        for (ln in wrapText(text, p, maxW)) {
            yy += lineH
            if (ln.isNotEmpty()) c.drawText(ln, x, yy, p)
        }
        return yy
    }

    private fun drawCentered(c: Canvas, text: String, p: Paint, centerX: Float, y: Float): Float {
        var yy = y
        p.textAlign = Paint.Align.CENTER
        yy += p.textSize
        c.drawText(text, centerX, yy, p)
        p.textAlign = Paint.Align.LEFT
        return yy
    }

    private fun drawFooter(c: Canvas, page: Int) {
        val p = paint(8f, false, C_MUTED)
        p.textAlign = Paint.Align.CENTER
        c.drawText("영단어 시험지 · $page / 2", PAGE_W / 2f, PAGE_H - 16f, p)
        p.textAlign = Paint.Align.LEFT
    }

    /* ── 1쪽: 시험지 ── */

    private fun drawExamPage(c: Canvas, paper: ExamPaper, s: Float): Float {
        val left = MARGIN
        val right = PAGE_W - MARGIN
        val w = right - left

        val titleP = paint(18f * s, true, C_TEXT)
        val subP = paint(8.6f * s, false, C_MUTED)
        val infoP = paint(9.8f * s, false, C_TEXT)
        val instrP = paint(9.8f * s, true, C_TEXT)
        val mainP = paint(11.2f * s, false, C_TEXT)
        val koP = paint(8.6f * s, false, C_MUTED)
        val ansP = paint(10f * s, false, C_TEXT)
        val hintP = paint(8.8f * s, false, C_GREEN)
        val optP = paint(10.4f * s, false, C_TEXT)
        val boxLine = linePaint(C_LINE, 0.7f)
        val thin = linePaint(C_SOFT_LINE, 0.6f)

        var y = MARGIN
        y = drawCentered(c, "영단어 시험지 · ${paper.kid} (${paper.grade})", titleP, PAGE_W / 2f, y)
        y = drawCentered(
            c,
            "기간 ${paper.start} ~ ${paper.end} · ${paper.poolCount}단어 중 ${paper.count}문제 · 문제당 ${EXAM_POINTS_PER_Q}점 (만점 ${paper.totalPoints}점)",
            subP, PAGE_W / 2f, y + 2f * s
        )

        // 날짜 / 기간 / 이름 / 점수 칸
        y += 7f * s
        val boxH = 25f * s
        c.drawRoundRect(RectF(left, y, right, y + boxH), 5f, 5f, boxLine)
        val baseY = y + boxH * 0.68f
        val c1 = left + 10f
        val c2 = left + w * 0.36f
        val c3 = left + w * 0.70f
        c.drawText("날짜  ______________", c1, baseY, infoP)
        c.drawText("이름  ______________", c2, baseY, infoP)
        c.drawText("점수  ______ / ${paper.totalPoints}점", c3, baseY, infoP)
        y += boxH + 8f * s

        // 문제 1~10
        for (q in paper.questions) {
            // 지시문 + 번호
            y = drawWrapped(c, "${q.no}. ${q.instruction}", instrP, left, y, w, 12.4f * s)
            // 본문 (예문·대화·영영풀이·뜻·단어)
            y = drawWrapped(c, q.mainText, mainP, left + 12f, y, w - 12f, 14.2f * s)
            // 모든 문항 [한글 해석]
            y = drawWrapped(c, "[한글 해석] ${q.ko}", koP, left + 12f, y, w - 12f, 11.4f * s)

            if (q.options.isEmpty()) {
                // 주관식 — 답 칸 + (첫 글자, 글자 수) 힌트
                y += 15.2f * s
                val ax = left + 12f
                c.drawText("답:", ax, y, ansP)
                val ux = ax + ansP.measureText("답: ") + 2f
                c.drawLine(ux, y + 2.5f, ux + 132f, y + 2.5f, thin)
                if (q.hint.isNotEmpty()) c.drawText(q.hint, ux + 140f, y, hintP)
            } else {
                // 선택형 — ① ② ③ ④ 보기
                val parts = q.options.mapIndexed { i, o -> "${choiceMark(i)} $o" }
                val gap = 10f * s
                val widths = parts.map { optP.measureText(it) }
                val total = widths.sum() + gap * (parts.size - 1)
                val x0 = left + 12f
                if (total <= w - 12f) {
                    y += 13.6f * s
                    var x = x0
                    for (i in parts.indices) {
                        c.drawText(parts[i], x, y, optP)
                        x += widths[i] + gap
                    }
                } else {
                    // 두 줄(2열) 배치
                    val colW = (w - 12f) / 2f
                    var col = 0
                    for (i in parts.indices) {
                        if (col == 0) y += 13.6f * s
                        c.drawText(parts[i], x0 + col * colW, y, optP)
                        col = (col + 1) % 2
                    }
                }
            }
            y += 8.4f * s
        }
        return y
    }

    /* ── 2쪽: 정답 및 변형 해설표 ── */

    private fun drawAnswerPage(c: Canvas, paper: ExamPaper, s: Float): Float {
        val left = MARGIN
        val right = PAGE_W - MARGIN
        val w = right - left

        val titleP = paint(16.5f * s, true, C_TEXT)
        val subP = paint(8.6f * s, false, C_MUTED)
        val headP = paint(11f * s, true, C_TEXT)
        val typeP = paint(8.4f * s, false, C_MUTED)
        val bodyP = paint(8.8f * s, false, C_SUB)
        val meanP = paint(9.2f * s, false, C_TEXT)
        val labelP = paint(8.4f * s, true, C_GREEN)
        val thin = linePaint(C_SOFT_LINE, 0.6f)

        var y = MARGIN
        y = drawCentered(c, "정답 및 변형 해설 · ${paper.kid} (${paper.grade})", titleP, PAGE_W / 2f, y)
        y = drawCentered(
            c,
            "기간 ${paper.start} ~ ${paper.end} · ${paper.count}문제 · 만점 ${paper.totalPoints}점 · 정답은 모두 원형 단어",
            subP, PAGE_W / 2f, y + 2f * s
        )
        y += 6f * s

        // 표 머리줄
        val headerH = 18f * s
        val fillP = Paint().apply {
            color = 0xFFF3F4F6.toInt()
            style = Paint.Style.FILL
        }
        c.drawRect(RectF(left, y, right, y + headerH), fillP)
        val hy = y + headerH * 0.7f
        val hp = paint(8.6f * s, true, C_TEXT)
        c.drawText("번호 · 정답 · 뜻 · 품사", left + 6f, hy, hp)
        hp.textAlign = Paint.Align.RIGHT
        c.drawText("어형 변형 해설 · 예문", right - 6f, hy, hp)
        hp.textAlign = Paint.Align.LEFT
        y += headerH + 2f * s

        for (q in paper.questions) {
            val word = paper.words.getOrNull(q.no - 1) ?: continue
            // 1) 번호 · 정답 · 뜻 · 품사
            val ansText = examAnswerDisplay(q)
            val headLine = "${q.no}.  $ansText"
            y += 13.4f * s
            c.drawText(headLine, left + 4f, y, headP)
            val hx = left + 4f + headP.measureText(headLine) + 8f
            val sense = if (q.answer.trim() == word.word.trim()) {
                "[${word.pos}] ${word.mean}"
            } else {
                // 뜻 맞추기(정답이 우리말 뜻) — 정답은 이미 앞에 있으니 단어·품사만
                "[${word.pos}] ${word.word}"
            }
            c.drawText(sense, hx, y, meanP)
            // 유형 이름 (오른쪽)
            typeP.textAlign = Paint.Align.RIGHT
            c.drawText(q.typeLabel, right - 4f, y, typeP)
            typeP.textAlign = Paint.Align.LEFT

            // 2) 어형 변형 해설 (복수/과거/진행·3인칭/파생)
            y += 10.8f * s
            c.drawText("변형", left + 14f, y, labelP)
            y = drawWrapped(c, inflectionNote(word), bodyP, left + 38f, y - 10.8f * s, w - 42f, 10.8f * s)

            // 3) 예문 (영어 · 한글 해석)
            c.drawText("예문", left + 14f, y + 10.4f * s, labelP)
            y = drawWrapped(c, word.exEn, bodyP, left + 38f, y, w - 42f, 10.4f * s)
            y = drawWrapped(c, word.exKo, bodyP, left + 38f, y, w - 42f, 10.4f * s)

            y += 5f * s
            c.drawLine(left, y, right, y, thin)
            y += 3f * s
        }
        return y
    }

    /* ─────────────────────────── 저장 · 공유 · 인쇄 ─────────────────────────── */

    /** 저장 결과 — fileName(파일 이름) · location(사람이 읽는 저장 위치) · file(공유용 캐시 사본) · uri(FileProvider URI) */
    data class SavedPdf(val fileName: String, val location: String, val file: File, val uri: Uri)

    /**
     * PDF 저장.
     *  1) 공유·인쇄용 캐시 사본 (`cacheDir/exam/파일명`) → FileProvider URI
     *  2) Android 10+ : MediaStore Downloads (`다운로드/파일명`) · 그 아래 : 앱 전용 Downloads 폴더
     */
    fun save(context: Context, fileName: String, bytes: ByteArray): SavedPdf {
        val name = if (fileName.lowercase(Locale.ROOT).endsWith(".pdf")) fileName else "$fileName.pdf"
        val dir = File(context.cacheDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        try {
            dir.listFiles()?.forEach { f -> if (f.isFile && f.name != name) f.delete() }
        } catch (_: Throwable) {
        }
        val file = File(dir, name)
        FileOutputStream(file).use { it.write(bytes) }
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        val location = saveToDownloads(context, name, bytes)
        return SavedPdf(name, location, file, uri)
    }

    private fun saveToDownloads(context: Context, name: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("다운로드 폴더에 저장할 수 없어요")
            try {
                val os = resolver.openOutputStream(item) ?: throw IOException("PDF 파일을 쓸 수 없어요")
                os.use { it.write(bytes) }
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(item, done, null, null)
            } catch (e: Throwable) {
                try {
                    resolver.delete(item, null, null)
                } catch (_: Throwable) {
                }
                throw e
            }
            var savedName = name
            try {
                resolver.query(item, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) savedName = cur.getString(0) ?: name
                }
            } catch (_: Throwable) {
            }
            return "다운로드/$savedName"
        }
        @Suppress("DEPRECATION")
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "Downloads")
        if (!base.exists()) base.mkdirs()
        val out = File(base, name)
        FileOutputStream(out).use { it.write(bytes) }
        return out.absolutePath
    }

    /** 공유 / 인쇄 선택창 — ACTION_SEND(application/pdf) + FileProvider 읽기 권한 */
    fun shareIntent(context: Context, saved: SavedPdf): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, saved.uri)
            putExtra(Intent.EXTRA_SUBJECT, saved.fileName)
            putExtra(Intent.EXTRA_TEXT, "영단어 시험지 PDF · ${saved.fileName}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, saved.fileName, saved.uri)
        }
        val chooser = Intent.createChooser(send, "공유 / 인쇄")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return chooser
    }

    /** 안드로이드 인쇄(PrintManager) — 만든 PDF 바이트를 그대로 인쇄 미리보기로 넘긴다 */
    fun print(context: Context, saved: SavedPdf, bytes: ByteArray) {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: throw IOException("이 기기에서는 인쇄를 쓸 수 없어요")
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .build()
        pm.print(saved.fileName, PdfBytesAdapter(saved.fileName, bytes), attrs)
    }

    /** 이미 만든 PDF 바이트(2쪽)를 인쇄 프레임워크에 그대로 넘기는 어댑터 */
    private class PdfBytesAdapter(private val jobName: String, private val bytes: ByteArray) : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder(jobName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(2)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback
        ) {
            try {
                if (destination == null) {
                    callback.onWriteFailed("인쇄 대상을 열 수 없어요")
                    return
                }
                FileOutputStream(destination.fileDescriptor).use { it.write(bytes) }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Throwable) {
                callback.onWriteFailed(e.message ?: "인쇄 파일을 쓸 수 없어요")
            }
        }
    }
}
