package com.blaster.pdf.engine

import android.graphics.Bitmap

/** Funciones nativas (PDFium). Llamar solo desde [PdfThread]. */
object PdfNative {
    init {
        System.loadLibrary("pdfium")
        System.loadLibrary("pdfjni")
        nInit()
    }

    external fun nInit()
    external fun nOpen(path: String, password: String?): Long
    external fun nLastError(): Int
    external fun nCreate(): Long
    external fun nClose(doc: Long)
    external fun nPageCount(doc: Long): Int
    external fun nPageSize(doc: Long, index: Int): FloatArray
    external fun nLoadPage(doc: Long, index: Int): Long
    external fun nClosePage(page: Long)
    external fun nPageWH(page: Long): FloatArray
    external fun nRender(page: Long, bitmap: Bitmap): Boolean
    external fun nObjects(page: Long, devW: Int, devH: Int): String
    external fun nFontData(page: Long, index: Int): ByteArray?
    external fun nObjFont(page: Long, index: Int): Long
    external fun nLoadFont(doc: Long, data: ByteArray, type1: Boolean): Long
    external fun nLoadStandardFont(doc: Long, name: String): Long
    external fun nCloseFont(font: Long)
    external fun nReplaceText(
        doc: Long, page: Long, indices: IntArray, lines: Array<String>,
        font: Long, newSize: Float, argb: Long, leading: Float, dx: Float, dy: Float,
    ): Boolean
    external fun nAddText(
        doc: Long, page: Long, font: Long, size: Float, lines: Array<String>,
        x: Float, y: Float, argb: Long, angleDeg: Float, leading: Float,
    ): Boolean
    external fun nRemoveObjects(page: Long, indices: IntArray): Boolean
    external fun nTransformObjects(
        page: Long, indices: IntArray,
        a: Double, b: Double, c: Double, d: Double, e: Double, f: Double,
    ): Boolean
    external fun nInsertImage(doc: Long, page: Long, bitmap: Bitmap, x: Float, y: Float, w: Float, h: Float): Boolean
    external fun nGetRotation(page: Long): Int
    external fun nSetRotation(page: Long, rot: Int)
    external fun nDeletePage(doc: Long, index: Int)
    external fun nMovePages(doc: Long, indices: IntArray, dest: Int): Boolean
    external fun nNewPage(doc: Long, index: Int, w: Float, h: Float): Boolean
    external fun nImportPages(dest: Long, src: Long, range: String?, index: Int): Boolean
    external fun nSave(doc: Long, path: String): Boolean
    external fun nSearch(page: Long, query: String, matchCase: Boolean, devW: Int, devH: Int): FloatArray
    external fun nDeviceToPage(page: Long, devW: Int, devH: Int, x: Float, y: Float): FloatArray
    external fun nPageText(page: Long): String

    const val ERR_PASSWORD = 4
    const val OBJ_TEXT = 1
    const val OBJ_PATH = 2
    const val OBJ_IMAGE = 3
    const val OBJ_FORM = 5
}
