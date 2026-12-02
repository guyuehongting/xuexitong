// Test to validate xskb.xls import
package com.example.homeworkreminder.schedule

import java.io.File
import org.junit.Test
import org.junit.Assert.*

class TestXskbImport {
    @Test
    fun xskbXlsImportsSuccessfully() {
        // Absolute path to xskb.xls in .profer/sessions
        val xskbPath = "E:\\xuexitong\\.profer\\sessions\\99f3b828-f719-4465-b595-9b89df33db8c\\xskb.xls"
        val file = File(xskbPath)
        
        if (!file.exists()) {
            println("Test file not found at: ${file.absolutePath}")
            System.err.println("SKIP: File not found")
            return
        }
        
        val bytes = file.readBytes()
        println("File size: ${bytes.size} bytes")
        println("Signature (first 8 bytes): ${bytes.take(8).joinToString(" ") { "%02x".format(it) }}")
        
        // Check file signature (OLE2 compound document)
        val isXls = SchoolXls.matches(bytes)
        println("Is valid XLS: $isXls")
        assertTrue("File should match BIFF8 OLE2 format", isXls)
        
        // Try to read the XLS cells
        val cells = SchoolXls.read(bytes)
        println("Parsed ${cells.size} cells from XLS")
        assertFalse("Should have parsed cells", cells.isEmpty())
        
        // Print cell structure
        cells.take(10).forEach { cell ->
            println("  Cell(${cell.row}, ${cell.col}): '${cell.text?.take(30)}'")
        }
        
        // Check for weekday headers
        val weekdayFound = cells.any { it.text?.contains("星期一") ?: false }
        assertTrue("Should find weekday headers", weekdayFound)
        println("Found weekday headers")
        
        // Try the full import decode
        try {
            val review = ScheduleImport.decode(bytes)
            println("✓ Import successful!")
            println("  Term: ${review.term}")
            println("  Total weeks: ${review.totalWeeks}")
            println("  Periods: ${review.periods.size}")
            println("  Records: ${review.records.size}")
            println("  Duplicates: ${review.duplicateCount}")
            println("  Anomalies: ${review.anomalies}")
            println("  Conflicts: ${review.conflicts}")
            
            // Basic validation
            assertTrue("Should have term", review.term.isNotBlank())
            assertTrue("Should have weeks", review.totalWeeks > 0)
            assertTrue("Should have periods", review.periods.isNotEmpty())
            assertTrue("Should have course records", review.records.isNotEmpty())
            
            // Print sample records
            println("\n  Sample records (first 3):")
            review.records.take(3).forEach { record ->
                println("    - '${record.name}' day=${record.day} ${record.from}-${record.to} weeks=${record.weeks} room='${record.room}'")
            }
            
        } catch (e: Exception) {
            println("✗ Import failed: ${e.message}")
            throw e
        }
    }
}
