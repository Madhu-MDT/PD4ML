# PD4ML HTML/CSS Renderer Application

Java 17 CLI application using **PD4ML 4.2.0** (`lib/pd4ml-4.2.0.jar`) to render HTML and CSS files into PDF (and optional PNG page previews).

## Important Note About JavaScript
PD4ML is a pure Java HTML/CSS layout engine and **does not execute client-side JavaScript** (`<script>` tags). Any DOM content or styles generated dynamically by JavaScript must be pre-rendered (e.g., server-side or via a headless browser) before passing the HTML to PD4ML.

## Web UI (Drag & Drop Upload)

Start the local web UI to upload and test your HTML, CSS, and JS files in the browser:

```powershell
.\run-ui.ps1
```

Then open `http://localhost:8080` to upload files, configure page size/margins, and compare the **PD4ML PDF**, **PD4ML PNG Pages**, and **Browser Live Preview (with JS)** tabs.

## Quick Start (CLI)

Run with the included sample (`samples/test-page.html` + `samples/styles.css` + `samples/app.js`):

```powershell
.\run.ps1
```

## Testing Your Own HTML / CSS / JS Files

Pass your HTML file path to `run.ps1` (relative links to CSS, images, etc. in the same folder are resolved automatically):

```powershell
.\run.ps1 -InputHtml "path\to\your-file.html" -OutputPdf "output\your-file.pdf"
```

Optional flags:
- `-PageSize A4` (`A4`, `LETTER`, `A3`, `LEGAL`, etc.)
- `-Landscape` (rotates page to landscape)
- `-Width 1024` (virtual HTML layout width in pixels)
- `-Margins "15,15,15,15"` (left, top, right, bottom in mm)
- `-Css "https://example.com/style.css","extra.css"` (invoke external CSS URLs or local CSS files)
- `-Images` (also exports rendered pages as PNGs in `output/pages/`)
