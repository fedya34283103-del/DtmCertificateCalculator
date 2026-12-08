package com.example.dtmcalc

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class StudentScoreRecord(
    val index: Int,
    val studentName: String,
    val block1Score: Double,
    val block1Note: String,
    val block2Score: Double,
    val block2Note: String,
    val mandatoryScore: Double,
    val mandatoryNote: String,
    val totalScore: Double
)

data class ParsedCertificate(
    val percent: Double?,
    val cefrLevel: String?,
    val targetBlock: TargetBlock
)

enum class TargetBlock {
    BLOCK_1,
    BLOCK_2,
    MANDATORY
}

class MainActivity : AppCompatActivity() {

    private val savedRecords = mutableListOf<StudentScoreRecord>()

    private val pickCertificateImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri?.let {
                findViewById<ImageView>(R.id.ivCertificatePreview).setImageURI(it)
                findViewById<TextView>(R.id.tvCertStatus).text =
                    "Rasm yuklandi, sertifikat tahlil qilinmoqda..."
                recognizeTextFromCertificate(it)
            }
        }

    private fun parseCertificateText(rawText: String): ParsedCertificate {
        val normalized = rawText.uppercase(Locale.ROOT)

        val cefrLevel = when {
            Regex("""\bC\s*1\b""").containsMatchIn(normalized) -> "C1"
            Regex("""\bB\s*2\b""").containsMatchIn(normalized) -> "B2"
            Regex("""\bB\s*1\b""").containsMatchIn(normalized) -> "B1"
            else -> null
        }

        val percentMatch = Regex("""(\d{1,3}(?:[.,]\d+)?)\s*%""").find(normalized)
        val rawPercent = percentMatch?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()

        val finalPercent = rawPercent ?: when (cefrLevel) {
            "C1" -> 100.0
            "B2" -> 75.0
            "B1" -> 60.0
            else -> null
        }

        val targetBlock = when {
            normalized.contains("MAJBURIY") ||
                normalized.contains("ONA TILI") ||
                normalized.contains("O'ZBEKISTON TARIXI") -> TargetBlock.MANDATORY

            normalized.contains("2-BLOK") ||
                normalized.contains("IKKINCHI") -> TargetBlock.BLOCK_2

            else -> TargetBlock.BLOCK_1
        }

        return ParsedCertificate(finalPercent, cefrLevel, targetBlock)
    }

    private fun recognizeTextFromCertificate(uri: Uri) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val tvCertStatus = findViewById<TextView>(R.id.tvCertStatus)
        val etCert1Percent = findViewById<EditText>(R.id.etCert1Percent)
        val cbCertBlock1 = findViewById<CheckBox>(R.id.cbCertBlock1)
        val etCert2Percent = findViewById<EditText>(R.id.etCert2Percent)
        val cbCertBlock2 = findViewById<CheckBox>(R.id.cbCertBlock2)
        val cbCertMandatory = findViewById<CheckBox>(R.id.cbCertMandatory)

        try {
            val image = InputImage.fromFilePath(this, uri)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    val parsed = parseCertificateText(visionText.text)
                    when (parsed.targetBlock) {
                        TargetBlock.BLOCK_1 -> {
                            cbCertBlock1.isChecked = true
                            parsed.percent?.let { etCert1Percent.setText(it.toString()) }
                        }
                        TargetBlock.BLOCK_2 -> {
                            cbCertBlock2.isChecked = true
                            parsed.percent?.let { etCert2Percent.setText(it.toString()) }
                        }
                        TargetBlock.MANDATORY -> {
                            cbCertMandatory.isChecked = true
                        }
                    }

                    val info = listOfNotNull(
                        parsed.cefrLevel?.let { "Daraja: $it" },
                        parsed.percent?.let { "Foiz: $it%" },
                        "Blok: ${parsed.targetBlock.name}"
                    ).joinToString(" | ")

                    tvCertStatus.text = "Sertifikat aniqlandi -> $info"
                }
                .addOnFailureListener { e ->
                    tvCertStatus.text = "OCR xatoligi: ${e.localizedMessage}"
                }
        } catch (e: Exception) {
            tvCertStatus.text = "Rasmni ochishda xatolik: ${e.localizedMessage}"
        }
    }

    private fun exportToExcelAndShare() {
        if (savedRecords.isEmpty()) {
            Toast.makeText(this, "Eksport qilish uchun kamida 1 ta natija qo‘shing!", Toast.LENGTH_SHORT).show()
            return
        }

        val workbook = XSSFWorkbook()
        val sheet = workbook.createSheet("DTM Natijalari")

        val headers = listOf(
            "№",
            "F.I.Sh.",
            "1-blok ball (93)",
            "1-blok izoh",
            "2-blok ball (63)",
            "2-blok izoh",
            "Majburiy fanlar (33)",
            "Majburiy izoh",
            "Jami ball (189)"
        )

        val headerRow = sheet.createRow(0)
        headers.forEachIndexed { colIndex, title ->
            headerRow.createCell(colIndex).setCellValue(title)
        }

        savedRecords.forEachIndexed { idx, rec ->
            val row = sheet.createRow(idx + 1)
            row.createCell(0).setCellValue(rec.index.toDouble())
            row.createCell(1).setCellValue(rec.studentName)
            row.createCell(2).setCellValue(rec.block1Score)
            row.createCell(3).setCellValue(rec.block1Note)
            row.createCell(4).setCellValue(rec.block2Score)
            row.createCell(5).setCellValue(rec.block2Note)
            row.createCell(6).setCellValue(rec.mandatoryScore)
            row.createCell(7).setCellValue(rec.mandatoryNote)
            row.createCell(8).setCellValue(rec.totalScore)
        }

        val exportDir = File(cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "dtm_sertifikat_natijalari.xlsx")
        FileOutputStream(file).use { out ->
            workbook.write(out)
        }
        workbook.close()

        val uri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            file
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "Excel faylni yuborish yoki saqlash"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etStudentName = findViewById<EditText>(R.id.etStudentName)
        val btnSelectImage = findViewById<Button>(R.id.btnSelectCertificate)
        val btnCalculate = findViewById<Button>(R.id.btnCalculate)
        val btnExportExcel = findViewById<Button>(R.id.btnExportExcel)

        val etBlock1Score = findViewById<EditText>(R.id.etBlock1Score)
        val cbCertBlock1 = findViewById<CheckBox>(R.id.cbCertBlock1)
        val etCert1Percent = findViewById<EditText>(R.id.etCert1Percent)

        val etBlock2Score = findViewById<EditText>(R.id.etBlock2Score)
        val cbCertBlock2 = findViewById<CheckBox>(R.id.cbCertBlock2)
        val etCert2Percent = findViewById<EditText>(R.id.etCert2Percent)

        val etMandatoryScore = findViewById<EditText>(R.id.etMandatoryScore)
        val cbCertMandatory = findViewById<CheckBox>(R.id.cbCertMandatory)

        val tvBreakdown = findViewById<TextView>(R.id.tvBreakdown)
        val tvTotalScore = findViewById<TextView>(R.id.tvTotalScore)
        val tvRecordsList = findViewById<TextView>(R.id.tvRecordsList)

        btnSelectImage.setOnClickListener {
            pickCertificateImage.launch("image/*")
        }

        btnCalculate.setOnClickListener {
            val studentName = etStudentName.text.toString().trim().ifEmpty {
                "Abituriyent #${savedRecords.size + 1}"
            }

            val b1Raw = etBlock1Score.text.toString().toDoubleOrNull() ?: 0.0
            val b1CertPct = etCert1Percent.text.toString().toDoubleOrNull() ?: 0.0
            val (b1Score, b1Note) = if (cbCertBlock1.isChecked && b1CertPct > 0.0) {
                (93.0 * (b1CertPct / 100.0)).coerceIn(0.0, 93.0) to "Sertifikat $b1CertPct%"
            } else {
                b1Raw.coerceIn(0.0, 93.0) to "Test"
            }

            val b2Raw = etBlock2Score.text.toString().toDoubleOrNull() ?: 0.0
            val b2CertPct = etCert2Percent.text.toString().toDoubleOrNull() ?: 0.0
            val (b2Score, b2Note) = if (cbCertBlock2.isChecked && b2CertPct > 0.0) {
                (63.0 * (b2CertPct / 100.0)).coerceIn(0.0, 63.0) to "Sertifikat $b2CertPct%"
            } else {
                b2Raw.coerceIn(0.0, 63.0) to "Test"
            }

            val mandRaw = etMandatoryScore.text.toString().toDoubleOrNull() ?: 0.0
            val (mandScore, mandNote) = if (cbCertMandatory.isChecked) {
                33.0 to "Sertifikat (33.0)"
            } else {
                mandRaw.coerceIn(0.0, 33.0) to "Test"
            }

            val total = b1Score + b2Score + mandScore

            val record = StudentScoreRecord(
                index = savedRecords.size + 1,
                studentName = studentName,
                block1Score = String.format(Locale.US, "%.1f", b1Score).toDouble(),
                block1Note = b1Note,
                block2Score = String.format(Locale.US, "%.1f", b2Score).toDouble(),
                block2Note = b2Note,
                mandatoryScore = String.format(Locale.US, "%.1f", mandScore).toDouble(),
                mandatoryNote = mandNote,
                totalScore = String.format(Locale.US, "%.1f", total).toDouble()
            )
            savedRecords.add(record)

            tvBreakdown.text =
                "• 1-blok [$b1Note]: ${record.block1Score} / 93.0\n" +
                "• 2-blok [$b2Note]: ${record.block2Score} / 63.0\n" +
                "• Majburiy [$mandNote]: ${record.mandatoryScore} / 33.0"

            tvTotalScore.text = "Jami ball ($studentName): ${record.totalScore} / 189.0"

            tvRecordsList.text = "Yig‘ilgan natijalar (${savedRecords.size} ta):\n" +
                savedRecords.joinToString("\n") {
                    "${it.index}. ${it.studentName} — ${it.totalScore} ball"
                }
        }

        btnExportExcel.setOnClickListener {
            exportToExcelAndShare()
        }
    }
}
