package es.dam2.sostenibilidad.pvpc;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.awt.Desktop;
import java.io.ByteArrayOutputStream;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Scanner;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WebServer {
    private static final int PORT = 8080;
    private static final int MAX_UPLOAD_BYTES = 20 * 1024 * 1024;
    private static final int MAX_REQUEST_BYTES = MAX_UPLOAD_BYTES + 64 * 1024;
    private static final Path WEB_DIRECTORY = Path.of("web");
    private static final Pattern BOUNDARY_PATTERN =
            Pattern.compile("(?:^|;)\\s*boundary=(?:\"([^\"]+)\"|([^;\\s]+))");

    private final ConfigLoader config;
    private final RegistroFacturas registro = new RegistroFacturas();

    private WebServer(ConfigLoader config) {
        this.config = config;
    }

    public static void main(String[] args) throws IOException {
        ConfigLoader config = cargarConfiguracion();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        WebServer application = new WebServer(config);
        server.createContext("/api/facturas", application::handleInvoice);
        server.createContext("/", application::handleStatic);
        server.setExecutor(Executors.newFixedThreadPool(4));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        server.start();
        String applicationUrl = "http://127.0.0.1:" + PORT;
        System.out.println("Calculadora PVPC disponible en " + applicationUrl);
        System.out.println("Deja esta ventana abierta mientras utilizas la aplicación.");
        openBrowser(applicationUrl);
    }

    private static void openBrowser(String applicationUrl) {
        if (!Desktop.isDesktopSupported()) {
            return;
        }
        Desktop desktop = Desktop.getDesktop();
        if (!desktop.isSupported(Desktop.Action.BROWSE)) {
            return;
        }
        try {
            desktop.browse(URI.create(applicationUrl));
        } catch (IOException | UnsupportedOperationException exception) {
            System.out.println("No se pudo abrir el navegador automáticamente. Visita "
                    + applicationUrl);
        }
    }

    private static ConfigLoader cargarConfiguracion() throws IOException {
        ConfigLoader config = ConfigLoader.load();
        if (config.getEsiosApiToken() != null) {
            return config;
        }

        char[] token;
        Console console = System.console();
        if (console != null) {
            token = console.readPassword("Token de ESIOS: ");
        } else {
            System.out.print("Token de ESIOS: ");
            try (Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8)) {
                token = scanner.hasNextLine() ? scanner.nextLine().toCharArray() : null;
            }
        }
        if (token == null || new String(token).isBlank()) {
            if (token != null) {
                Arrays.fill(token, '\0');
            }
            throw new IllegalStateException(
                    "No se recibió el token. Define ESIOS_API_TOKEN o config/local.properties.");
        }
        try {
            return config.withEsiosApiToken(new String(token));
        } finally {
            Arrays.fill(token, '\0');
        }
    }

    private void handleStatic(HttpExchange exchange) throws IOException {
        String requestPath = exchange.getRequestURI().getPath();
        String resource = switch (requestPath) {
            case "/", "/index.html" -> "index.html";
            case "/styles.css" -> "styles.css";
            case "/app.js" -> "app.js";
            default -> null;
        };
        if (resource == null) {
            send(exchange, 404, "text/plain; charset=utf-8", "No encontrado.".getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (!"GET".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");
            send(exchange, 405, "text/plain; charset=utf-8", "Método no permitido.".getBytes(StandardCharsets.UTF_8));
            return;
        }

        Path file = WEB_DIRECTORY.resolve(resource);
        if (!Files.isRegularFile(file)) {
            send(exchange, 404, "text/plain; charset=utf-8",
                    "No se encontraron los archivos de la aplicación web.".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String contentType = resource.endsWith(".css")
                ? "text/css; charset=utf-8"
                : resource.endsWith(".js")
                        ? "text/javascript; charset=utf-8"
                        : "text/html; charset=utf-8";
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        send(exchange, 200, contentType, Files.readAllBytes(file));
    }

    private void handleInvoice(HttpExchange exchange) throws IOException {
        if (!"/api/facturas".equals(exchange.getRequestURI().getPath())) {
            sendJson(exchange, 404, "{\"error\":\"Ruta no encontrada.\"}");
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "POST");
            sendJson(exchange, 405, "{\"error\":\"Método no permitido.\"}");
            return;
        }
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin != null && !isLocalOrigin(origin)) {
            sendJson(exchange, 403, "{\"error\":\"Origen no permitido.\"}");
            return;
        }

        try {
            byte[] requestBody = readRequestBody(exchange);
            Map<String, Part> parts = parseMultipart(
                    requestBody, exchange.getRequestHeaders().getFirst("Content-Type"));
            FacturaCalculator.Factura factura = calcularFactura(parts);
            sendJson(exchange, 200, toJson(factura));
        } catch (PayloadTooLargeException exception) {
            sendJson(exchange, 413, "{\"error\":\"El archivo supera el límite de 20 MB.\"}");
        } catch (BadRequestException | IllegalArgumentException exception) {
            sendJson(exchange, 400, jsonObject("error", exception.getMessage()));
        } catch (EsiosException exception) {
            sendJson(exchange, 502,
                    jsonObject("error", "No se pudo consultar ESIOS: " + exception.getMessage()));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            sendJson(exchange, 503, "{\"error\":\"La consulta a ESIOS fue interrumpida.\"}");
        } catch (IOException exception) {
            sendJson(exchange, 500, "{\"error\":\"No se pudo procesar o guardar la factura.\"}");
        }
    }

    private FacturaCalculator.Factura calcularFactura(Map<String, Part> parts)
            throws IOException, InterruptedException, BadRequestException, EsiosException {
        String nombre = requiredField(parts, "nombre");
        String apellidos = requiredField(parts, "apellidos");
        String zonaValue = requiredField(parts, "zona");
        String filename = safeFilename(requiredField(parts, "nombreArchivo"));
        Part upload = parts.get("archivo");
        if (upload == null || upload.data().length == 0) {
            throw new BadRequestException("Selecciona un archivo de consumo que no esté vacío.");
        }
        if (upload.data().length > MAX_UPLOAD_BYTES) {
            throw new PayloadTooLargeException();
        }

        Optional<ZonaFiscal> parsedZone = ZonaFiscal.parse(zonaValue);
        if (parsedZone.isEmpty()) {
            throw new BadRequestException("Selecciona una zona válida.");
        }
        ZonaFiscal zona = parsedZone.orElseThrow();
        Path uploadedFile = null;
        Path convertedFile = null;
        try {
            String extension = extension(filename);
            Path uploadDirectory = Path.of("cache", "subidas");
            Files.createDirectories(uploadDirectory);
            uploadedFile = Files.createTempFile(uploadDirectory, "consumo-", extension);
            Files.write(uploadedFile, upload.data(), StandardOpenOption.TRUNCATE_EXISTING);

            Path csvFile = uploadedFile;
            if (extension.equals(".xlsx") || extension.equals(".xlsm")) {
                Path conversionDirectory = Path.of("cache", "entradas");
                Files.createDirectories(conversionDirectory);
                convertedFile = Files.createTempFile(
                        conversionDirectory, "consumo-convertido-", ".csv");
                csvFile = new XlsxToCsvConverter(config.getTimezone())
                        .convertir(uploadedFile, convertedFile);
            }

            List<ConsumoCsvReader.RegistroConsumo> consumption;
            try {
                consumption = new ConsumoCsvReader(config).leer(csvFile);
            } catch (IllegalArgumentException exception) {
                String message = exception.getMessage() == null
                        ? "El archivo de consumo no tiene un formato válido."
                        : exception.getMessage().replace(csvFile.toString(), filename);
                throw new BadRequestException(message);
            }
            if (consumption.isEmpty()) {
                throw new BadRequestException("El archivo no contiene registros de consumo.");
            }

            LocalDate startDate = consumption.stream()
                    .map(row -> row.instante().atZone(config.getTimezone()).toLocalDate())
                    .min(LocalDate::compareTo)
                    .orElseThrow();
            LocalDate endDate = consumption.stream()
                    .map(row -> row.instante().atZone(config.getTimezone()).toLocalDate())
                    .max(LocalDate::compareTo)
                    .orElseThrow();

            Map<Instant, BigDecimal> prices;
            try {
                prices = new EsiosClient(config).getHourlyPrices(startDate, endDate);
            } catch (IOException exception) {
                throw new EsiosException(exception.getMessage(), exception);
            }

            FacturaCalculator.Factura invoice = new FacturaCalculator(config).calcular(
                    consumption,
                    prices,
                    new FacturaCalculator.DatosFactura(
                            nombre,
                            apellidos,
                            zona,
                            Path.of(filename),
                            ZonedDateTime.now(config.getTimezone())));
            registro.registrar(invoice);
            registro.registrarDetalle(invoice);
            return invoice;
        } finally {
            if (uploadedFile != null) {
                Files.deleteIfExists(uploadedFile);
            }
            if (convertedFile != null) {
                Files.deleteIfExists(convertedFile);
            }
        }
    }

    private static String requiredField(Map<String, Part> parts, String name)
            throws BadRequestException {
        Part part = parts.get(name);
        String value = part == null
                ? ""
                : new String(part.data(), StandardCharsets.UTF_8).strip();
        if (value.isEmpty()) {
            throw new BadRequestException("Completa todos los campos obligatorios.");
        }
        if (name.equals("nombre") || name.equals("apellidos")) {
            value = Normalizer.normalize(value.replaceAll("\\s+", " "), Normalizer.Form.NFC);
            int maximumLength = name.equals("nombre") ? 100 : 150;
            if (value.length() > maximumLength) {
                throw new BadRequestException("El campo " + name + " es demasiado largo.");
            }
        }
        return value;
    }

    private static String safeFilename(String filename) throws BadRequestException {
        String portable = filename.replace('\\', '/');
        String baseName = portable.substring(portable.lastIndexOf('/') + 1).strip();
        if (baseName.isEmpty() || baseName.length() > 255) {
            throw new BadRequestException("El nombre del archivo no es válido.");
        }
        extension(baseName);
        return baseName;
    }

    private static String extension(String filename) throws BadRequestException {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".csv")) {
            return ".csv";
        }
        if (lower.endsWith(".xlsx")) {
            return ".xlsx";
        }
        if (lower.endsWith(".xlsm")) {
            return ".xlsm";
        }
        if (lower.endsWith(".xls")) {
            throw new BadRequestException(
                    "El formato Excel .xls no está soportado. Guarda el archivo como .xlsx.");
        }
        throw new BadRequestException("Usa un archivo CSV, XLSX o XLSM.");
    }

    private static Map<String, Part> parseMultipart(byte[] body, String contentType)
            throws BadRequestException {
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT)
                .startsWith("multipart/form-data")) {
            throw new BadRequestException("La solicitud debe incluir un archivo.");
        }
        Matcher boundaryMatcher = BOUNDARY_PATTERN.matcher(contentType);
        if (!boundaryMatcher.find()) {
            throw new BadRequestException("La carga del archivo no tiene un formato válido.");
        }
        String boundaryValue = boundaryMatcher.group(1) != null
                ? boundaryMatcher.group(1)
                : boundaryMatcher.group(2);
        String bodyText = new String(body, StandardCharsets.ISO_8859_1);
        String delimiter = "--" + boundaryValue;
        Map<String, Part> parts = new HashMap<>();
        int marker = bodyText.indexOf(delimiter);
        if (marker < 0) {
            throw new BadRequestException("La carga del archivo no tiene un formato válido.");
        }

        while (marker >= 0) {
            int partStart = marker + delimiter.length();
            if (bodyText.startsWith("--", partStart)) {
                break;
            }
            if (bodyText.startsWith("\r\n", partStart)) {
                partStart += 2;
            }
            int headersEnd = bodyText.indexOf("\r\n\r\n", partStart);
            int nextMarker = headersEnd < 0
                    ? -1
                    : bodyText.indexOf(delimiter, headersEnd + 4);
            if (headersEnd < 0 || nextMarker < 0) {
                throw new BadRequestException("La carga del archivo está incompleta.");
            }

            String headers = bodyText.substring(partStart, headersEnd);
            String disposition = headerValue(headers, "Content-Disposition");
            String fieldName = parameter(disposition, "name");
            if (fieldName != null) {
                int contentEnd = nextMarker;
                if (contentEnd >= 2 && bodyText.startsWith("\r\n", contentEnd - 2)) {
                    contentEnd -= 2;
                }
                byte[] data = bodyText.substring(headersEnd + 4, contentEnd)
                        .getBytes(StandardCharsets.ISO_8859_1);
                parts.put(fieldName, new Part(data));
            }
            marker = nextMarker;
        }
        return parts;
    }

    private static String headerValue(String headers, String headerName) {
        for (String line : headers.split("\r\n")) {
            int separator = line.indexOf(':');
            if (separator > 0 && line.substring(0, separator).trim()
                    .equalsIgnoreCase(headerName)) {
                return line.substring(separator + 1).trim();
            }
        }
        return "";
    }

    private static String parameter(String header, String parameterName) {
        for (String piece : header.split(";")) {
            int equals = piece.indexOf('=');
            if (equals > 0 && piece.substring(0, equals).trim()
                    .equalsIgnoreCase(parameterName)) {
                String value = piece.substring(equals + 1).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    return value.substring(1, value.length() - 1);
                }
                return value;
            }
        }
        return null;
    }

    private static boolean isLocalOrigin(String value) {
        try {
            URI origin = URI.create(value);
            String host = origin.getHost();
            return "http".equalsIgnoreCase(origin.getScheme())
                    && origin.getPort() == PORT
                    && ("127.0.0.1".equalsIgnoreCase(host)
                            || "localhost".equalsIgnoreCase(host));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static byte[] readRequestBody(HttpExchange exchange)
            throws IOException, PayloadTooLargeException {
        long contentLength = -1;
        String header = exchange.getRequestHeaders().getFirst("Content-Length");
        if (header != null) {
            try {
                contentLength = Long.parseLong(header);
            } catch (NumberFormatException ignored) {
                contentLength = -1;
            }
        }
        if (contentLength > MAX_REQUEST_BYTES) {
            throw new PayloadTooLargeException();
        }
        try (InputStream input = exchange.getRequestBody();
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (output.size() + read > MAX_REQUEST_BYTES) {
                    throw new PayloadTooLargeException();
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private String toJson(FacturaCalculator.Factura invoice) {
        StringBuilder json = new StringBuilder("{");
        appendString(json, "fechaEmision", invoice.fechaEmision().toString());
        appendString(json, "nombre", invoice.nombre());
        appendString(json, "apellidos", invoice.apellidos());
        appendString(json, "zona", invoice.zona().nombreVisible());
        appendString(json, "archivo", Path.of(invoice.archivoCsvOrigen()).getFileName().toString());
        var firstRecord = invoice.detalleEnergia().get(0);
        var lastRecord = invoice.detalleEnergia().get(invoice.detalleEnergia().size() - 1);
        appendString(json, "periodoDesde",
                firstRecord.instante().atZone(config.getTimezone()).toLocalDate().toString());
        appendString(json, "periodoHasta",
                lastRecord.instante().atZone(config.getTimezone()).toLocalDate().toString());
        appendNumber(json, "diasFacturados", Integer.toString(invoice.diasFacturados()));
        appendNumber(json, "consumoTotalKwh", invoice.consumoTotalKwh().toPlainString());
        appendNumber(json, "energia", invoice.terminoEnergia().toPlainString());
        appendNumber(json, "potenciaP1", invoice.terminoPotenciaP1().toPlainString());
        appendNumber(json, "potenciaP2", invoice.terminoPotenciaP2().toPlainString());
        appendNumber(json, "bonoSocial", invoice.bonoSocial().toPlainString());
        appendNumber(json, "iee", invoice.iee().toPlainString());
        appendNumber(json, "alquilerContador", invoice.alquilerContador().toPlainString());
        appendNumber(json, "baseImponible", invoice.baseImpuestoIndirecto().toPlainString());
        appendString(json, "impuestoNombre", invoice.nombreImpuestoIndirecto());
        appendNumber(json, "impuestoPorcentaje",
                invoice.porcentajeImpuestoIndirecto().toPlainString());
        appendNumber(json, "impuestoImporte", invoice.impuestoIndirecto().toPlainString());
        appendNumber(json, "potenciaP1Kw", config.getPotenciaP1Kw().toPlainString());
        appendNumber(json, "potenciaP1PrecioDia", config.getPotenciaP1PrecioDia().toPlainString());
        appendNumber(json, "potenciaP2Kw", config.getPotenciaP2Kw().toPlainString());
        appendNumber(json, "potenciaP2PrecioDia", config.getPotenciaP2PrecioDia().toPlainString());
        appendNumber(json, "bonoSocialPrecioDia", config.getBonoSocialPrecioDia().toPlainString());
        appendNumber(json, "contadorAlquilerPrecioDia",
                config.getContadorAlquilerPrecioDia().toPlainString());
        appendNumber(json, "ieePorcentaje", config.getImpuestoIeePorcentaje().toPlainString());
        appendNumber(json, "ieeMinimoEurosMwh", config.getIeeMinimoEurosMwh().toPlainString());
        json.append("\"ieeMinimoActivado\":")
                .append(config.isIeeMinimoActivado())
                .append(",\"registros\":[");
        for (int i = 0; i < invoice.detalleEnergia().size(); i++) {
            FacturaCalculator.DetalleHora record = invoice.detalleEnergia().get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append('{')
                    .append("\"fechaHora\":")
                    .append(jsonString(record.instante().atZone(config.getTimezone())
                            .toOffsetDateTime().toString()))
                    .append(",\"consumoKwh\":").append(record.consumoKwh().toPlainString())
                    .append(",\"precioKwh\":").append(record.precioKwh().toPlainString())
                    .append(",\"importe\":").append(record.importe().toPlainString())
                    .append('}');
        }
        json.append("],");
        appendNumber(json, "total", invoice.totalFactura().toPlainString());
        json.append("\"guardada\":true}");
        return json.toString();
    }

    private static void appendString(StringBuilder json, String name, String value) {
        json.append(jsonString(name)).append(':').append(jsonString(value)).append(',');
    }

    private static void appendNumber(StringBuilder json, String name, String value) {
        json.append(jsonString(name)).append(':').append(value).append(',');
    }

    private static String jsonObject(String name, String value) {
        return "{\"" + name + "\":" + jsonString(value) + "}";
    }

    private static String jsonString(String value) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\b' -> result.append("\\b");
                case '\f' -> result.append("\\f");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> {
                    if (character < 0x20) {
                        result.append(String.format("\\u%04x", (int) character));
                    } else {
                        result.append(character);
                    }
                }
            }
        }
        return result.append('"').toString();
    }

    private static void sendJson(HttpExchange exchange, int status, String json)
            throws IOException {
        send(exchange, status, "application/json; charset=utf-8",
                json.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(
            HttpExchange exchange, int status, String contentType, byte[] content)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, content.length);
        try (var response = exchange.getResponseBody()) {
            response.write(content);
        }
    }

    private record Part(byte[] data) {
    }

    private static final class BadRequestException extends Exception {
        private BadRequestException(String message) {
            super(message);
        }
    }

    private static final class PayloadTooLargeException extends IOException {
    }

    private static final class EsiosException extends Exception {
        private EsiosException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
