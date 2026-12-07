# Blaster PDF

Editor de PDF para Android enfocado en **editar el texto original con su fuente original**.

## Descargar

Última versión (link fijo, sirve para la app Downloader):

```
https://github.com/BlasterG10/Blaster-PDF/releases/latest/download/BlasterPDF.apk
```

## Qué hace

- **Editar texto existente** conservando la fuente original del PDF.
  - Si las letras que escribes ya existen en la fuente incrustada → se usa la fuente original tal cual.
  - Si la fuente del PDF está completa → se vuelve a incrustar.
  - Si faltan letras → busca la misma fuente en *Mis fuentes* o en el sistema; si no, usa una gemela
    métrica incluida (Liberation Sans = Arial, Liberation Serif = Times, Liberation Mono = Courier,
    Carlito = Calibri, Caladea = Cambria). La app te avisa antes de aplicar.
- Cambiar tamaño y color, mover (mantener presionado y arrastrar), borrar texto.
- Agregar texto nuevo, imágenes y firma dibujada a mano; resaltar líneas.
- Buscar texto, deshacer / rehacer.
- Páginas: girar, borrar, mover, duplicar, insertar en blanco, extraer, unir otro PDF, dividir.
- Marca de agua, exportar página como imagen, imágenes → PDF, PDF en blanco.
- Abre PDFs con contraseña.

## Cómo funciona

- Motor: [PDFium](https://pdfium.googlesource.com/pdfium/) (el de Google Chrome) vía JNI
  (`app/src/main/cpp/pdfjni.cpp`), binarios de [bblanchon/pdfium-binaries](https://github.com/bblanchon/pdfium-binaries).
- Interfaz: Kotlin + Jetpack Compose.
- Cada push a `main` compila el APK en GitHub Actions y lo publica como *release*.

## Compilar en tu PC

```
./scripts/fetch-pdfium.sh
./gradlew assembleRelease
```

## Licencias

Fuentes incluidas: Liberation (SIL OFL 1.1), Carlito y Caladea (SIL OFL 1.1). PDFium: BSD-3.
