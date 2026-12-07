// Puente JNI entre Kotlin y PDFium.
// Todas las llamadas deben hacerse desde un solo hilo (PDFium no es thread-safe).
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>

#include <cmath>
#include <cstdio>
#include <cstring>
#include <map>
#include <string>
#include <vector>

#include "fpdfview.h"
#include "fpdf_edit.h"
#include "fpdf_text.h"
#include "fpdf_save.h"
#include "fpdf_ppo.h"

#define LOG_TAG "BlasterPDF"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_blaster_pdf_engine_PdfNative_##name

template <typename T>
static inline T H(jlong v) { return reinterpret_cast<T>(static_cast<intptr_t>(v)); }
template <typename T>
static inline jlong L(T p) { return static_cast<jlong>(reinterpret_cast<intptr_t>(p)); }

// ---------- utilidades de texto ----------
static std::vector<FPDF_WCHAR> toWide(JNIEnv* env, jstring s) {
    std::vector<FPDF_WCHAR> out;
    if (!s) { out.push_back(0); return out; }
    jsize len = env->GetStringLength(s);
    const jchar* chars = env->GetStringChars(s, nullptr);
    out.reserve(len + 1);
    for (jsize i = 0; i < len; i++) out.push_back(static_cast<FPDF_WCHAR>(chars[i]));
    out.push_back(0);
    env->ReleaseStringChars(s, chars);
    return out;
}

static void jsonEscapeUtf16(std::u16string& out, const std::u16string& in) {
    for (char16_t c : in) {
        switch (c) {
            case u'"': out += u"\\\""; break;
            case u'\\': out += u"\\\\"; break;
            case u'\n': out += u"\\n"; break;
            case u'\r': out += u"\\r"; break;
            case u'\t': out += u"\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", (unsigned)c);
                    for (char* p = buf; *p; p++) out += (char16_t)*p;
                } else {
                    out += c;
                }
        }
    }
}

static void append(std::u16string& out, const char* ascii) {
    for (const char* p = ascii; *p; p++) out += (char16_t)(unsigned char)*p;
}

static void appendNum(std::u16string& out, double v) {
    char buf[48];
    if (!std::isfinite(v)) v = 0;
    snprintf(buf, sizeof(buf), "%.4f", v);
    append(out, buf);
}

static std::u16string latin1(const char* s) {
    std::u16string r;
    for (const char* p = s; *p; p++) r += (char16_t)(unsigned char)*p;
    return r;
}

static jstring toJString(JNIEnv* env, const std::u16string& s) {
    return env->NewString(reinterpret_cast<const jchar*>(s.data()), (jsize)s.size());
}

static std::u16string objText(FPDF_PAGEOBJECT obj, FPDF_TEXTPAGE tp) {
    unsigned long n = FPDFTextObj_GetText(obj, tp, nullptr, 0);
    if (n <= 2) return std::u16string();
    std::vector<FPDF_WCHAR> buf(n / 2 + 1, 0);
    FPDFTextObj_GetText(obj, tp, buf.data(), n);
    std::u16string r;
    for (size_t i = 0; i < buf.size() && buf[i] != 0; i++) r += (char16_t)buf[i];
    return r;
}

// ---------- caché de claves de fuente ----------
static std::map<FPDF_FONT, std::string> gFontKeys;

static std::string fontKey(FPDF_FONT font) {
    auto it = gFontKeys.find(font);
    if (it != gFontKeys.end()) return it->second;
    size_t len = 0;
    std::string key;
    char name[256] = {0};
    FPDFFont_GetBaseFontName(font, name, sizeof(name));
    if (FPDFFont_GetFontData(font, nullptr, 0, &len) && len > 0) {
        std::vector<uint8_t> data(len);
        size_t got = 0;
        FPDFFont_GetFontData(font, data.data(), len, &got);
        uint64_t h = 1469598103934665603ULL;
        for (size_t i = 0; i < got; i++) { h ^= data[i]; h *= 1099511628211ULL; }
        char buf[64];
        snprintf(buf, sizeof(buf), "%zx-%llx", got, (unsigned long long)h);
        key = std::string(name) + "#" + buf;
    } else {
        key = std::string(name) + "#std";
    }
    gFontKeys[font] = key;
    return key;
}

// ---------- coordenadas ----------
static void pageToDev(FPDF_PAGE page, int w, int h, double x, double y, double& dx, double& dy) {
    // Para precisión usamos una escala x16 y luego dividimos.
    const int S = 16;
    int ix = 0, iy = 0;
    FPDF_PageToDevice(page, 0, 0, w * S, h * S, 0, x, y, &ix, &iy);
    dx = ix / (double)S;
    dy = iy / (double)S;
}

static void rectToDev(FPDF_PAGE page, int w, int h, float l, float b, float r, float t,
                      double out[4]) {
    double xs[4], ys[4];
    pageToDev(page, w, h, l, t, xs[0], ys[0]);
    pageToDev(page, w, h, r, t, xs[1], ys[1]);
    pageToDev(page, w, h, l, b, xs[2], ys[2]);
    pageToDev(page, w, h, r, b, xs[3], ys[3]);
    double minx = xs[0], maxx = xs[0], miny = ys[0], maxy = ys[0];
    for (int i = 1; i < 4; i++) {
        minx = std::min(minx, xs[i]); maxx = std::max(maxx, xs[i]);
        miny = std::min(miny, ys[i]); maxy = std::max(maxy, ys[i]);
    }
    out[0] = minx; out[1] = miny; out[2] = maxx; out[3] = maxy;
}

// PDFium, al reescribir la página, solo sabe escribir colores RGB o gris. Los colores en CMYK,
// ICC, CalRGB, etc. quedarían sin color (= NEGRO). Antes de regenerar convertimos todos los
// colores de la página a su equivalente RGB.
static void normalizeColors(FPDF_PAGE page) {
    int n = FPDFPage_CountObjects(page);
    for (int i = 0; i < n; i++) {
        FPDF_PAGEOBJECT o = FPDFPage_GetObject(page, i);
        if (!o) continue;
        int type = FPDFPageObj_GetType(o);
        if (type == FPDF_PAGEOBJ_IMAGE || type == FPDF_PAGEOBJ_FORM) continue;
        unsigned int R = 0, G = 0, B = 0, A = 255;
        if (FPDFPageObj_GetFillColor(o, &R, &G, &B, &A)) FPDFPageObj_SetFillColor(o, R, G, B, A);
        R = G = B = 0; A = 255;
        if (FPDFPageObj_GetStrokeColor(o, &R, &G, &B, &A)) FPDFPageObj_SetStrokeColor(o, R, G, B, A);
    }
}

static FPDF_BOOL generate(FPDF_PAGE page) {
    normalizeColors(page);
    return FPDFPage_GenerateContent(page);
}

// ---------- ciclo de vida ----------
FN(void, nInit)(JNIEnv*, jobject) {
    FPDF_InitLibrary();
}

FN(jlong, nOpen)(JNIEnv* env, jobject, jstring path, jstring password) {
    gFontKeys.clear();
    const char* p = env->GetStringUTFChars(path, nullptr);
    const char* pw = password ? env->GetStringUTFChars(password, nullptr) : nullptr;
    FPDF_DOCUMENT doc = FPDF_LoadDocument(p, pw);
    env->ReleaseStringUTFChars(path, p);
    if (pw) env->ReleaseStringUTFChars(password, pw);
    return L(doc);
}

FN(jint, nLastError)(JNIEnv*, jobject) { return (jint)FPDF_GetLastError(); }

FN(jlong, nCreate)(JNIEnv*, jobject) {
    gFontKeys.clear();
    return L(FPDF_CreateNewDocument());
}

FN(void, nClose)(JNIEnv*, jobject, jlong doc) {
    gFontKeys.clear();
    if (doc) FPDF_CloseDocument(H<FPDF_DOCUMENT>(doc));
}

FN(jint, nPageCount)(JNIEnv*, jobject, jlong doc) {
    return FPDF_GetPageCount(H<FPDF_DOCUMENT>(doc));
}

FN(jfloatArray, nPageSize)(JNIEnv* env, jobject, jlong doc, jint index) {
    FS_SIZEF size{0, 0};
    FPDF_GetPageSizeByIndexF(H<FPDF_DOCUMENT>(doc), index, &size);
    jfloat v[2] = {size.width, size.height};
    jfloatArray arr = env->NewFloatArray(2);
    env->SetFloatArrayRegion(arr, 0, 2, v);
    return arr;
}

FN(jlong, nLoadPage)(JNIEnv*, jobject, jlong doc, jint index) {
    return L(FPDF_LoadPage(H<FPDF_DOCUMENT>(doc), index));
}

FN(void, nClosePage)(JNIEnv*, jobject, jlong page) {
    if (page) FPDF_ClosePage(H<FPDF_PAGE>(page));
}

FN(jfloatArray, nPageWH)(JNIEnv* env, jobject, jlong page) {
    FPDF_PAGE p = H<FPDF_PAGE>(page);
    jfloat v[2] = {FPDF_GetPageWidthF(p), FPDF_GetPageHeightF(p)};
    jfloatArray arr = env->NewFloatArray(2);
    env->SetFloatArrayRegion(arr, 0, 2, v);
    return arr;
}

// ---------- render ----------
FN(jboolean, nRender)(JNIEnv* env, jobject, jlong page, jobject bitmap) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    FPDF_BITMAP bmp = FPDFBitmap_CreateEx((int)info.width, (int)info.height, FPDFBitmap_BGRA, pixels,
                                          (int)info.stride);
    if (bmp) {
        FPDFBitmap_FillRect(bmp, 0, 0, (int)info.width, (int)info.height, 0xFFFFFFFF);
        FPDF_RenderPageBitmap(bmp, H<FPDF_PAGE>(page), 0, 0, (int)info.width, (int)info.height, 0,
                              FPDF_ANNOT | FPDF_REVERSE_BYTE_ORDER);
        FPDFBitmap_Destroy(bmp);
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return bmp ? JNI_TRUE : JNI_FALSE;
}

// ---------- objetos de la página ----------
// Devuelve JSON: [{"i":0,"t":1,"r":[x0,y0,x1,y1],"txt":"..","fk":"..","fn":"..","fam":"..",
//                  "fl":0,"w":400,"it":0,"emb":1,"sz":12,"m":[a,b,c,d,e,f],"col":-16777216,"rm":0}]
// Coordenadas "r" en el espacio de dispositivo de devW x devH.
FN(jstring, nObjects)(JNIEnv* env, jobject, jlong pageH, jint devW, jint devH) {
    FPDF_PAGE page = H<FPDF_PAGE>(pageH);
    FPDF_TEXTPAGE tp = FPDFText_LoadPage(page);
    std::u16string out = u"[";
    int n = FPDFPage_CountObjects(page);
    bool first = true;
    for (int i = 0; i < n; i++) {
        FPDF_PAGEOBJECT obj = FPDFPage_GetObject(page, i);
        if (!obj) continue;
        int type = FPDFPageObj_GetType(obj);
        float l = 0, b = 0, r = 0, t = 0;
        if (!FPDFPageObj_GetBounds(obj, &l, &b, &r, &t)) continue;
        double dr[4];
        rectToDev(page, devW, devH, l, b, r, t, dr);
        if (!first) out += u",";
        first = false;
        append(out, "{\"i\":");
        appendNum(out, i);
        append(out, ",\"t\":");
        appendNum(out, type);
        append(out, ",\"r\":[");
        appendNum(out, dr[0]); out += u",";
        appendNum(out, dr[1]); out += u",";
        appendNum(out, dr[2]); out += u",";
        appendNum(out, dr[3]);
        append(out, "],\"pr\":[");
        appendNum(out, l); out += u",";
        appendNum(out, b); out += u",";
        appendNum(out, r); out += u",";
        appendNum(out, t);
        append(out, "]");
        FS_MATRIX m{1, 0, 0, 1, 0, 0};
        FPDFPageObj_GetMatrix(obj, &m);
        append(out, ",\"m\":[");
        appendNum(out, m.a); out += u",";
        appendNum(out, m.b); out += u",";
        appendNum(out, m.c); out += u",";
        appendNum(out, m.d); out += u",";
        appendNum(out, m.e); out += u",";
        appendNum(out, m.f);
        append(out, "]");
        if (type == FPDF_PAGEOBJ_TEXT && tp) {
            std::u16string txt = objText(obj, tp);
            append(out, ",\"txt\":\"");
            jsonEscapeUtf16(out, txt);
            append(out, "\"");
            FPDF_FONT font = FPDFTextObj_GetFont(obj);
            if (font) {
                char name[256] = {0};
                char fam[256] = {0};
                FPDFFont_GetBaseFontName(font, name, sizeof(name));
                FPDFFont_GetFamilyName(font, fam, sizeof(fam));
                int angle = 0;
                FPDFFont_GetItalicAngle(font, &angle);
                append(out, ",\"fk\":\"");
                jsonEscapeUtf16(out, latin1(fontKey(font).c_str()));
                append(out, "\",\"fn\":\"");
                jsonEscapeUtf16(out, latin1(name));
                append(out, "\",\"fam\":\"");
                jsonEscapeUtf16(out, latin1(fam));
                append(out, "\",\"fl\":");
                appendNum(out, FPDFFont_GetFlags(font));
                append(out, ",\"w\":");
                appendNum(out, FPDFFont_GetWeight(font));
                append(out, ",\"it\":");
                appendNum(out, angle);
                append(out, ",\"emb\":");
                appendNum(out, FPDFFont_GetIsEmbedded(font));
            }
            float size = 0;
            FPDFTextObj_GetFontSize(obj, &size);
            append(out, ",\"sz\":");
            appendNum(out, size);
            unsigned int R = 0, G = 0, B = 0, A = 255;
            FPDFPageObj_GetFillColor(obj, &R, &G, &B, &A);
            long long argb = ((long long)A << 24) | (R << 16) | (G << 8) | B;
            append(out, ",\"col\":");
            appendNum(out, (double)argb);
            append(out, ",\"rm\":");
            appendNum(out, FPDFTextObj_GetTextRenderMode(obj));
        }
        append(out, "}");
    }
    out += u"]";
    if (tp) FPDFText_ClosePage(tp);
    return toJString(env, out);
}

FN(jbyteArray, nFontData)(JNIEnv* env, jobject, jlong pageH, jint index) {
    FPDF_PAGEOBJECT obj = FPDFPage_GetObject(H<FPDF_PAGE>(pageH), index);
    if (!obj || FPDFPageObj_GetType(obj) != FPDF_PAGEOBJ_TEXT) return nullptr;
    FPDF_FONT font = FPDFTextObj_GetFont(obj);
    if (!font) return nullptr;
    size_t len = 0;
    if (!FPDFFont_GetFontData(font, nullptr, 0, &len) || len == 0) return nullptr;
    std::vector<uint8_t> data(len);
    size_t got = 0;
    if (!FPDFFont_GetFontData(font, data.data(), len, &got)) return nullptr;
    jbyteArray arr = env->NewByteArray((jsize)got);
    env->SetByteArrayRegion(arr, 0, (jsize)got, reinterpret_cast<const jbyte*>(data.data()));
    return arr;
}

FN(jlong, nObjFont)(JNIEnv*, jobject, jlong pageH, jint index) {
    FPDF_PAGEOBJECT obj = FPDFPage_GetObject(H<FPDF_PAGE>(pageH), index);
    if (!obj || FPDFPageObj_GetType(obj) != FPDF_PAGEOBJ_TEXT) return 0;
    return L(FPDFTextObj_GetFont(obj));
}

// ---------- fuentes ----------
FN(jlong, nLoadFont)(JNIEnv* env, jobject, jlong doc, jbyteArray data, jboolean type1) {
    jsize len = env->GetArrayLength(data);
    std::vector<uint8_t> buf(len);
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(buf.data()));
    FPDF_FONT f = FPDFText_LoadFont(H<FPDF_DOCUMENT>(doc), buf.data(), (uint32_t)len,
                                    type1 ? FPDF_FONT_TYPE1 : FPDF_FONT_TRUETYPE, 1);
    return L(f);
}

FN(jlong, nLoadStandardFont)(JNIEnv* env, jobject, jlong doc, jstring name) {
    const char* n = env->GetStringUTFChars(name, nullptr);
    FPDF_FONT f = FPDFText_LoadStandardFont(H<FPDF_DOCUMENT>(doc), n);
    env->ReleaseStringUTFChars(name, n);
    return L(f);
}

FN(void, nCloseFont)(JNIEnv*, jobject, jlong font) {
    if (font) FPDFFont_Close(H<FPDF_FONT>(font));
}

// ---------- edición de texto ----------
static void removeObj(FPDF_PAGE page, FPDF_PAGEOBJECT obj) {
    if (FPDFPage_RemoveObject(page, obj)) FPDFPageObj_Destroy(obj);
}

static int indexOfObj(FPDF_PAGE page, FPDF_PAGEOBJECT obj) {
    int n = FPDFPage_CountObjects(page);
    for (int i = 0; i < n; i++)
        if (FPDFPage_GetObject(page, i) == obj) return i;
    return -1;
}

static FPDF_PAGEOBJECT makeText(FPDF_DOCUMENT doc, FPDF_FONT font, float size,
                                const std::vector<FPDF_WCHAR>& text, FS_MATRIX m,
                                unsigned R, unsigned G, unsigned B, unsigned A, int renderMode) {
    FPDF_PAGEOBJECT obj = FPDFPageObj_CreateTextObj(doc, font, size);
    if (!obj) return nullptr;
    FPDFText_SetText(obj, text.data());
    FPDFPageObj_SetMatrix(obj, &m);
    FPDFPageObj_SetFillColor(obj, R, G, B, A);
    FPDFPageObj_SetStrokeColor(obj, R, G, B, A);
    if (renderMode >= 0) FPDFTextObj_SetTextRenderMode(obj, (FPDF_TEXT_RENDERMODE)renderMode);
    return obj;
}

// Reemplaza el texto de los objetos `indices` (el primero define posición, tamaño y color).
// font == 0  -> usar la fuente original (SetText sobre el primer objeto).
// size <= 0  -> mantener tamaño.  argb == 0 -> mantener color.
// lines: cada línea va un renglón más abajo (interlineado = leading * tamaño).
FN(jboolean, nReplaceText)(JNIEnv* env, jobject, jlong docH, jlong pageH, jintArray indices,
                           jobjectArray lines, jlong fontH, jfloat newSize, jlong argb,
                           jfloat leading, jfloat dx, jfloat dy) {
    FPDF_DOCUMENT doc = H<FPDF_DOCUMENT>(docH);
    FPDF_PAGE page = H<FPDF_PAGE>(pageH);
    jsize ni = env->GetArrayLength(indices);
    if (ni == 0) return JNI_FALSE;
    std::vector<jint> idx(ni);
    env->GetIntArrayRegion(indices, 0, ni, idx.data());
    std::vector<FPDF_PAGEOBJECT> objs;
    for (jint i : idx) {
        FPDF_PAGEOBJECT o = FPDFPage_GetObject(page, i);
        if (o && FPDFPageObj_GetType(o) == FPDF_PAGEOBJ_TEXT) objs.push_back(o);
    }
    if (objs.empty()) return JNI_FALSE;
    FPDF_PAGEOBJECT firstObj = objs[0];
    int insertAt = indexOfObj(page, firstObj);

    FS_MATRIX m{1, 0, 0, 1, 0, 0};
    FPDFPageObj_GetMatrix(firstObj, &m);
    m.e += dx;
    m.f += dy;
    float size = 0;
    FPDFTextObj_GetFontSize(firstObj, &size);
    if (newSize > 0) size = newSize;
    unsigned R = 0, G = 0, B = 0, A = 255;
    FPDFPageObj_GetFillColor(firstObj, &R, &G, &B, &A);
    if (argb != 0) {
        A = (unsigned)((argb >> 24) & 0xFF);
        R = (unsigned)((argb >> 16) & 0xFF);
        G = (unsigned)((argb >> 8) & 0xFF);
        B = (unsigned)(argb & 0xFF);
    }
    int rm = FPDFTextObj_GetTextRenderMode(firstObj);
    FPDF_FONT origFont = FPDFTextObj_GetFont(firstObj);
    FPDF_FONT useFont = fontH ? H<FPDF_FONT>(fontH) : origFont;

    jsize nl = env->GetArrayLength(lines);
    float lead = (leading > 0 ? leading : 1.2f) * size;

    std::vector<FPDF_PAGEOBJECT> created;
    int startLine = 0;
    if (!fontH && nl > 0) {
        // Línea 0: modificar el objeto original (conserva espaciado, recortes, etc.).
        jstring s0 = (jstring)env->GetObjectArrayElement(lines, 0);
        std::vector<FPDF_WCHAR> w0 = toWide(env, s0);
        env->DeleteLocalRef(s0);
        FPDFText_SetText(firstObj, w0.data());
        if (dx != 0 || dy != 0) FPDFPageObj_Transform(firstObj, 1, 0, 0, 1, dx, dy);
        if (newSize > 0) FPDFTextObj_SetFontSize(firstObj, size);
        if (argb != 0) {
            FPDFPageObj_SetFillColor(firstObj, R, G, B, A);
            FPDFPageObj_SetStrokeColor(firstObj, R, G, B, A);
        }
        startLine = 1;
    }
    for (jsize k = startLine; k < nl; k++) {
        jstring s = (jstring)env->GetObjectArrayElement(lines, k);
        std::vector<FPDF_WCHAR> w = toWide(env, s);
        env->DeleteLocalRef(s);
        if (w.size() <= 1) continue;  // línea vacía: solo avanza el renglón
        FS_MATRIX mk = m;
        mk.e = m.e - k * lead * m.c;
        mk.f = m.f - k * lead * m.d;
        FPDF_PAGEOBJECT o = makeText(doc, useFont, size, w, mk, R, G, B, A, rm);
        if (o) created.push_back(o);
    }
    // Quitar objetos viejos.
    for (size_t i = 0; i < objs.size(); i++) {
        if (i == 0 && !fontH) continue;
        removeObj(page, objs[i]);
    }
    // Insertar los nuevos en la posición original (mismo orden de dibujo).
    for (size_t i = 0; i < created.size(); i++) {
        int count = FPDFPage_CountObjects(page);
        int pos = insertAt < 0 ? count : std::min(insertAt + (int)i + (fontH ? 0 : 1), count);
        if (!FPDFPage_InsertObjectAtIndex(page, created[i], (unsigned long)pos))
            FPDFPage_InsertObject(page, created[i]);
    }
    return generate(page) ? JNI_TRUE : JNI_FALSE;
}

// Agrega texto nuevo. x,y = origen de la línea base en coordenadas de página.
FN(jboolean, nAddText)(JNIEnv* env, jobject, jlong docH, jlong pageH, jlong fontH,
                       jfloat size, jobjectArray lines, jfloat x, jfloat y, jlong argb,
                       jfloat angleDeg, jfloat leading) {
    FPDF_DOCUMENT doc = H<FPDF_DOCUMENT>(docH);
    FPDF_PAGE page = H<FPDF_PAGE>(pageH);
    if (!fontH) return JNI_FALSE;
    double rad = angleDeg * M_PI / 180.0;
    float cs = (float)cos(rad), sn = (float)sin(rad);
    unsigned A = (unsigned)((argb >> 24) & 0xFF), R = (unsigned)((argb >> 16) & 0xFF),
             G = (unsigned)((argb >> 8) & 0xFF), B = (unsigned)(argb & 0xFF);
    float lead = (leading > 0 ? leading : 1.2f) * size;
    jsize nl = env->GetArrayLength(lines);
    bool any = false;
    for (jsize k = 0; k < nl; k++) {
        jstring s = (jstring)env->GetObjectArrayElement(lines, k);
        std::vector<FPDF_WCHAR> w = toWide(env, s);
        env->DeleteLocalRef(s);
        if (w.size() <= 1) continue;
        FS_MATRIX m{cs, sn, -sn, cs, 0, 0};
        m.e = x - k * lead * m.c;
        m.f = y - k * lead * m.d;
        FPDF_PAGEOBJECT o = makeText(doc, H<FPDF_FONT>(fontH), size, w, m, R, G, B, A, 0);
        if (o) {
            FPDFPage_InsertObject(page, o);
            any = true;
        }
    }
    if (!any) return JNI_FALSE;
    return generate(page) ? JNI_TRUE : JNI_FALSE;
}

FN(jboolean, nRemoveObjects)(JNIEnv* env, jobject, jlong pageH, jintArray indices) {
    FPDF_PAGE page = H<FPDF_PAGE>(pageH);
    jsize n = env->GetArrayLength(indices);
    std::vector<jint> idx(n);
    env->GetIntArrayRegion(indices, 0, n, idx.data());
    std::vector<FPDF_PAGEOBJECT> objs;
    for (jint i : idx) {
        FPDF_PAGEOBJECT o = FPDFPage_GetObject(page, i);
        if (o) objs.push_back(o);
    }
    for (auto o : objs) removeObj(page, o);
    return generate(page) ? JNI_TRUE : JNI_FALSE;
}

FN(jboolean, nTransformObjects)(JNIEnv* env, jobject, jlong pageH, jintArray indices, jdouble a,
                                jdouble b, jdouble c, jdouble d, jdouble e, jdouble f) {
    FPDF_PAGE page = H<FPDF_PAGE>(pageH);
    jsize n = env->GetArrayLength(indices);
    std::vector<jint> idx(n);
    env->GetIntArrayRegion(indices, 0, n, idx.data());
    std::vector<FPDF_PAGEOBJECT> objs;
    for (jint i : idx) {
        FPDF_PAGEOBJECT o = FPDFPage_GetObject(page, i);
        if (o) objs.push_back(o);
    }
    for (auto o : objs) FPDFPageObj_Transform(o, a, b, c, d, e, f);
    return generate(page) ? JNI_TRUE : JNI_FALSE;
}

// ---------- imágenes ----------
FN(jboolean, nInsertImage)(JNIEnv* env, jobject, jlong docH, jlong pageH, jobject bitmap,
                           jfloat x, jfloat y, jfloat w, jfloat h) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    int bw = (int)info.width, bh = (int)info.height;
    bool hasAlpha = false;
    for (int yy = 0; yy < bh && !hasAlpha; yy++) {
        const uint8_t* src = static_cast<const uint8_t*>(pixels) + yy * info.stride;
        for (int xx = 0; xx < bw; xx++)
            if (src[xx * 4 + 3] != 255) { hasAlpha = true; break; }
    }
    FPDF_BITMAP fb = FPDFBitmap_Create(bw, bh, hasAlpha ? 1 : 0);
    if (!fb) { AndroidBitmap_unlockPixels(env, bitmap); return JNI_FALSE; }
    uint8_t* dst = static_cast<uint8_t*>(FPDFBitmap_GetBuffer(fb));
    int dstride = FPDFBitmap_GetStride(fb);
    for (int yy = 0; yy < bh; yy++) {
        const uint8_t* src = static_cast<const uint8_t*>(pixels) + yy * info.stride;
        uint8_t* d = dst + yy * dstride;
        for (int xx = 0; xx < bw; xx++) {
            uint8_t r = src[xx * 4], g = src[xx * 4 + 1], b = src[xx * 4 + 2], a = src[xx * 4 + 3];
            // Android guarda alfa premultiplicado: deshacerlo.
            if (a != 0 && a != 255) {
                r = (uint8_t)std::min(255, r * 255 / a);
                g = (uint8_t)std::min(255, g * 255 / a);
                b = (uint8_t)std::min(255, b * 255 / a);
            }
            d[xx * 4] = b; d[xx * 4 + 1] = g; d[xx * 4 + 2] = r; d[xx * 4 + 3] = hasAlpha ? a : 255;
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    FPDF_PAGEOBJECT img = FPDFPageObj_NewImageObj(H<FPDF_DOCUMENT>(docH));
    bool ok = img && FPDFImageObj_SetBitmap(nullptr, 0, img, fb);
    FPDFBitmap_Destroy(fb);
    if (!ok) {
        if (img) FPDFPageObj_Destroy(img);
        return JNI_FALSE;
    }
    FPDFImageObj_SetMatrix(img, w, 0, 0, h, x, y);
    FPDFPage_InsertObject(H<FPDF_PAGE>(pageH), img);
    return generate(H<FPDF_PAGE>(pageH)) ? JNI_TRUE : JNI_FALSE;
}

// ---------- páginas ----------
FN(jint, nGetRotation)(JNIEnv*, jobject, jlong page) { return FPDFPage_GetRotation(H<FPDF_PAGE>(page)); }

FN(void, nSetRotation)(JNIEnv*, jobject, jlong page, jint rot) {
    FPDFPage_SetRotation(H<FPDF_PAGE>(page), ((rot % 4) + 4) % 4);
}

FN(void, nDeletePage)(JNIEnv*, jobject, jlong doc, jint index) {
    FPDFPage_Delete(H<FPDF_DOCUMENT>(doc), index);
}

FN(jboolean, nMovePages)(JNIEnv* env, jobject, jlong doc, jintArray indices, jint dest) {
    jsize n = env->GetArrayLength(indices);
    std::vector<int> idx(n);
    env->GetIntArrayRegion(indices, 0, n, reinterpret_cast<jint*>(idx.data()));
    return FPDF_MovePages(H<FPDF_DOCUMENT>(doc), idx.data(), (unsigned long)n, dest) ? JNI_TRUE
                                                                                   : JNI_FALSE;
}

FN(jboolean, nNewPage)(JNIEnv*, jobject, jlong doc, jint index, jfloat w, jfloat h) {
    FPDF_PAGE p = FPDFPage_New(H<FPDF_DOCUMENT>(doc), index, w, h);
    if (!p) return JNI_FALSE;
    FPDFPage_GenerateContent(p);
    FPDF_ClosePage(p);
    return JNI_TRUE;
}

FN(jboolean, nImportPages)(JNIEnv* env, jobject, jlong dest, jlong src, jstring range,
                           jint index) {
    const char* r = range ? env->GetStringUTFChars(range, nullptr) : nullptr;
    FPDF_BOOL ok = FPDF_ImportPages(H<FPDF_DOCUMENT>(dest), H<FPDF_DOCUMENT>(src), r, index);
    if (r) env->ReleaseStringUTFChars(range, r);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// ---------- guardar ----------
struct FileWriter {
    FPDF_FILEWRITE base;
    FILE* fp;
};

static int writeBlock(FPDF_FILEWRITE* self, const void* data, unsigned long size) {
    FileWriter* w = reinterpret_cast<FileWriter*>(self);
    return fwrite(data, 1, size, w->fp) == size ? 1 : 0;
}

FN(jboolean, nSave)(JNIEnv* env, jobject, jlong doc, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    FILE* fp = fopen(p, "wb");
    env->ReleaseStringUTFChars(path, p);
    if (!fp) return JNI_FALSE;
    FileWriter w;
    w.base.version = 1;
    w.base.WriteBlock = writeBlock;
    w.fp = fp;
    FPDF_BOOL ok = FPDF_SaveAsCopy(H<FPDF_DOCUMENT>(doc), &w.base, FPDF_NO_INCREMENTAL);
    fclose(fp);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// ---------- búsqueda ----------
// Devuelve rectángulos [x0,y0,x1,y1]* en coordenadas de dispositivo devW x devH.
FN(jfloatArray, nSearch)(JNIEnv* env, jobject, jlong pageH, jstring query, jboolean matchCase,
                         jint devW, jint devH) {
    FPDF_PAGE page = H<FPDF_PAGE>(pageH);
    std::vector<float> rects;
    FPDF_TEXTPAGE tp = FPDFText_LoadPage(page);
    if (tp) {
        std::vector<FPDF_WCHAR> q = toWide(env, query);
        FPDF_SCHHANDLE sh = FPDFText_FindStart(tp, q.data(), matchCase ? FPDF_MATCHCASE : 0, 0);
        if (sh) {
            while (FPDFText_FindNext(sh)) {
                int start = FPDFText_GetSchResultIndex(sh);
                int count = FPDFText_GetSchCount(sh);
                int nr = FPDFText_CountRects(tp, start, count);
                for (int i = 0; i < nr; i++) {
                    double l = 0, t = 0, r = 0, b = 0;
                    if (!FPDFText_GetRect(tp, i, &l, &t, &r, &b)) continue;
                    double dr[4];
                    rectToDev(page, devW, devH, (float)l, (float)b, (float)r, (float)t, dr);
                    for (double v : dr) rects.push_back((float)v);
                }
            }
            FPDFText_FindClose(sh);
        }
        FPDFText_ClosePage(tp);
    }
    jfloatArray arr = env->NewFloatArray((jsize)rects.size());
    if (!rects.empty()) env->SetFloatArrayRegion(arr, 0, (jsize)rects.size(), rects.data());
    return arr;
}

FN(jfloatArray, nDeviceToPage)(JNIEnv* env, jobject, jlong pageH, jint devW, jint devH, jfloat x,
                               jfloat y) {
    const int S = 16;
    double px = 0, py = 0;
    FPDF_DeviceToPage(H<FPDF_PAGE>(pageH), 0, 0, devW * S, devH * S, 0, (int)lround(x * S),
                      (int)lround(y * S), &px, &py);
    jfloat v[2] = {(float)px, (float)py};
    jfloatArray arr = env->NewFloatArray(2);
    env->SetFloatArrayRegion(arr, 0, 2, v);
    return arr;
}

FN(jstring, nPageText)(JNIEnv* env, jobject, jlong pageH) {
    FPDF_TEXTPAGE tp = FPDFText_LoadPage(H<FPDF_PAGE>(pageH));
    std::u16string r;
    if (tp) {
        int n = FPDFText_CountChars(tp);
        if (n > 0) {
            std::vector<unsigned short> buf(n + 1, 0);
            FPDFText_GetText(tp, 0, n, buf.data());
            for (int i = 0; i < n && buf[i]; i++) r += (char16_t)buf[i];
        }
        FPDFText_ClosePage(tp);
    }
    return toJString(env, r);
}
