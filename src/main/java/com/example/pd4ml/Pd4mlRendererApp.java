package com.example.pd4ml;

import com.pd4ml.Dimensions;
import com.pd4ml.PD4ML;
import com.pd4ml.PageMargins;
import com.pd4ml.PageSize;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * CLI application to render an HTML file (with linked CSS/images) to PDF using
 * PD4ML 4.x.
 */
public class Pd4mlRendererApp {

    private static final Pattern SCRIPT_TAG_PATTERN = Pattern.compile("<script\\b", Pattern.CASE_INSENSITIVE);

    public static void main(String[] args) {
        String inputPath = "samples/test-page.html";
        String outputPath = "output/rendered.pdf";
        String pageSizeName = "A4";
        boolean landscape = false;
        int htmlWidth = 1024;
        float[] marginsMm = new float[] { 15f, 15f, 15f, 15f };
        boolean renderImages = false;
        List<String> externalCssList = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--input":
                case "-i":
                    inputPath = requireValue(args, ++i, "--input");
                    break;
                case "--output":
                case "-o":
                    outputPath = requireValue(args, ++i, "--output");
                    break;
                case "--page-size":
                case "-p":
                    pageSizeName = requireValue(args, ++i, "--page-size").toUpperCase(Locale.ROOT);
                    break;
                case "--landscape":
                case "-l":
                    landscape = true;
                    break;
                case "--width":
                case "-w":
                    htmlWidth = Integer.parseInt(requireValue(args, ++i, "--width"));
                    break;
                case "--margins":
                case "-m":
                    marginsMm = parseMargins(requireValue(args, ++i, "--margins"));
                    break;
                case "--images":
                    renderImages = true;
                    break;
                case "--css":
                case "-c":
                    externalCssList.add(requireValue(args, ++i, "--css"));
                    break;
                case "--help":
                case "-h":
                    printUsage();
                    return;
                default:
                    System.err.println("Unknown option: " + args[i]);
                    printUsage();
                    System.exit(1);
            }
        }

        File inputFile = new File(inputPath).getAbsoluteFile();
        if (!inputFile.isFile()) {
            System.err.println("Input HTML file not found: " + inputFile.getAbsolutePath());
            System.exit(1);
        }

        File outputFile = new File(outputPath).getAbsoluteFile();
        File outputDir = outputFile.getParentFile();
        if (outputDir != null && !outputDir.exists() && !outputDir.mkdirs()) {
            System.err.println("Failed to create output directory: " + outputDir.getAbsolutePath());
            System.exit(1);
        }

        try {
            String htmlPreview = Files.readString(inputFile.toPath(), StandardCharsets.UTF_8);
            if (SCRIPT_TAG_PATTERN.matcher(htmlPreview).find()) {
                System.out.println("[Note] <script> tag detected in " + inputFile.getName()
                        + ". PD4ML renders HTML/CSS natively and does NOT execute client-side JavaScript.");
            }

            PD4ML pd4ml = new PD4ML();
            PageSize pageSize = resolvePageSize(pageSizeName);
            if (landscape) {
                pageSize = pageSize.rotate();
            }

            pd4ml.setPageSize(pageSize);
            pd4ml.setPageMargins(new PageMargins(
                    marginsMm[0], marginsMm[1], marginsMm[2], marginsMm[3], Dimensions.Units.MM));
            pd4ml.setHtmlWidth(htmlWidth);

            for (String cssRef : externalCssList) {
                URL cssUrl = resolveCssUrl(cssRef);
                pd4ml.addStyle(cssUrl, true);
                System.out.println("External CSS  : " + cssUrl);
            }

            System.out.println("PD4ML version : " + PD4ML.getVersion()
                    + (pd4ml.isDemoMode() ? " (Evaluation/Demo mode)" : " (Licensed)"));
            System.out.println("Input HTML    : " + inputFile.getAbsolutePath());
            System.out.println("Output PDF    : " + outputFile.getAbsolutePath());
            System.out.println("Page layout   : " + pageSizeName + (landscape ? " Landscape" : " Portrait")
                    + ", width=" + htmlWidth + "px");

            pd4ml.readHTML(inputFile.toURI().toURL());

            try (OutputStream out = new FileOutputStream(outputFile)) {
                pd4ml.writePDF(out);
            }
            System.out.println("PDF generated successfully (" + outputFile.length() + " bytes).");

            if (renderImages) {
                File pagesDir = new File(outputDir, "pages");
                if (!pagesDir.exists()) {
                    pagesDir.mkdirs();
                }
                pd4ml.renderAsImages(pagesDir, "page", "png");
                System.out.println("Page PNG previews written to: " + pagesDir.getAbsolutePath());
            }
        } catch (Exception e) {
            System.err.println("Error rendering HTML to PDF: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static URL resolveCssUrl(String ref) throws Exception {
        String trimmed = ref.trim();
        java.util.regex.Matcher hrefMatcher = Pattern.compile(
                "href\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE).matcher(trimmed);
        if (hrefMatcher.find()) {
            trimmed = hrefMatcher.group(1).trim();
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("file:")) {
            return new URL(trimmed);
        }
        File cssFile = new File(trimmed).getAbsoluteFile();
        if (!cssFile.isFile()) {
            throw new IllegalArgumentException("External CSS file not found: " + cssFile.getAbsolutePath());
        }
        return cssFile.toURI().toURL();
    }

    private static PageSize resolvePageSize(String name) {
        try {
            PageSize ps = PageSize.getInstance(name);
            if (ps != null) {
                return ps;
            }
        } catch (Exception ignored) {
        }
        try {
            Object fieldVal = PageSize.class.getField(name).get(null);
            if (fieldVal instanceof PageSize) {
                return (PageSize) fieldVal;
            }
        } catch (Exception ignored) {
        }
        throw new IllegalArgumentException("Unsupported page size: " + name);
    }

    private static String requireValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }

    private static float[] parseMargins(String raw) {
        String[] parts = raw.split(",");
        if (parts.length != 4) {
            throw new IllegalArgumentException("Margins must have 4 comma-separated values (left,top,right,bottom)");
        }
        float[] result = new float[4];
        for (int i = 0; i < 4; i++) {
            result[i] = Float.parseFloat(parts[i].trim());
        }
        return result;
    }

    private static void printUsage() {
        System.out.println("Usage: java ... com.example.pd4ml.Pd4mlRendererApp [options]");
        System.out.println("  -i, --input <file>        Input HTML file (default: samples/test-page.html)");
        System.out.println("  -o, --output <file>       Output PDF file (default: output/rendered.pdf)");
        System.out.println("  -p, --page-size <name>    Page size: A4, LETTER, A3, LEGAL... (default: A4)");
        System.out.println("  -l, --landscape           Rotate page to landscape");
        System.out.println("  -w, --width <px>          Virtual HTML width in pixels (default: 1024)");
        System.out.println("  -m, --margins <l,t,r,b>   Margins in mm (default: 15,15,15,15)");
        System.out.println("  -c, --css <url-or-file>   External CSS URL or file path (repeatable)");
        System.out.println("      --images              Also export rendered pages as PNG images");
        System.out.println("  -h, --help                Show this help");
    }
}
