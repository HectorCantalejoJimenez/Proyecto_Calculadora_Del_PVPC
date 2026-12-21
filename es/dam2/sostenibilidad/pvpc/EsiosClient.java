package es.dam2.sostenibilidad.pvpc;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EsiosClient {
    private static final String ACCEPT_HEADER = "application/json; application/vnd.esios-api-v1+json";
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final Pattern VALUES_ARRAY_PATTERN = Pattern.compile("\"values\"\\s*:\\s*\\[");
    private static final Pattern DATETIME_PATTERN =
            Pattern.compile("\"datetime\"\\s*:\\s*\"([^\"\\\\]+)\"");
    private static final Pattern DATETIME_UTC_PATTERN =
            Pattern.compile("\"datetime_utc\"\\s*:\\s*\"([^\"\\\\]+)\"");
    private static final Pattern VALUE_PATTERN = Pattern.compile(
            "\"value\"\\s*:\\s*(?:\"(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)\""
                    + "|(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?))");

    private final String baseUrl;
    private final int indicatorId;
    private final int geoId;
    private final String apiToken;
    private final ZoneId zoneId;
    private final Path cacheDirectory;
    private final HttpClient httpClient;

    public EsiosClient(ConfigLoader config) {
        this(config, Path.of("cache"));
    }

    public EsiosClient(ConfigLoader config, Path cacheDirectory) {
        Objects.requireNonNull(config, "config");
        this.baseUrl = config.getEsiosBaseUrl().replaceAll("/+$", "");
        this.indicatorId = config.getEsiosIndicatorPvpc();
        this.geoId = config.getEsiosGeoId();
        this.apiToken = config.getEsiosApiToken();
        this.zoneId = config.getTimezone();
        this.cacheDirectory = Objects.requireNonNull(cacheDirectory, "cacheDirectory");
        this.httpClient = HttpClient.newHttpClient();
    }

    public Map<Instant, BigDecimal> getHourlyPrices(LocalDate startDate, LocalDate endDate)
            throws IOException, InterruptedException {
        Objects.requireNonNull(startDate, "startDate");
        Objects.requireNonNull(endDate, "endDate");
        if (endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("La fecha final no puede ser anterior a la fecha inicial.");
        }

        Path cacheFile = cacheFile(startDate, endDate);
        String json;
        if (Files.exists(cacheFile)) {
            json = Files.readString(cacheFile, StandardCharsets.UTF_8);
        } else {
            json = download(startDate, endDate);
            Files.createDirectories(cacheDirectory);
            Files.writeString(cacheFile, json, StandardCharsets.UTF_8);
        }
        return parsePrices(json);
    }

    private Path cacheFile(LocalDate startDate, LocalDate endDate) {
        String filename = "esios_" + indicatorId + "_" + geoId + "_"
                + startDate + "_" + endDate + ".json";
        return cacheDirectory.resolve(filename);
    }

    private String download(LocalDate startDate, LocalDate endDate)
            throws IOException, InterruptedException {
        if (apiToken == null || apiToken.isBlank()) {
            throw new IllegalStateException(
                    "Falta el token de ESIOS. Define ESIOS_API_TOKEN o config/local.properties "
                            + "(esios.api.token) para consultar la API.");
        }

        OffsetDateTime start = startDate.atStartOfDay(zoneId).toOffsetDateTime();
        OffsetDateTime end = endDate.plusDays(1).atStartOfDay(zoneId)
                .minusSeconds(1).toOffsetDateTime();
        URI uri = URI.create(baseUrl + "/" + indicatorId
                + "?start_date=" + encode(start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                + "&end_date=" + encode(end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                + "&geo_ids%5B%5D=" + geoId);

        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("x-api-key", apiToken)
                .header("Accept", ACCEPT_HEADER)
                .header("Content-Type", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("La API de ESIOS respondió con HTTP " + response.statusCode() + ".");
        }
        return response.body();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static Map<Instant, BigDecimal> parsePrices(String json) throws IOException {
        Matcher valuesMatcher = VALUES_ARRAY_PATTERN.matcher(json);
        if (!valuesMatcher.find()) {
            throw new IOException("La respuesta JSON de ESIOS no contiene el array 'values'.");
        }

        TreeMap<Instant, BigDecimal> prices = new TreeMap<>();
        int arrayStart = valuesMatcher.end() - 1;
        boolean inString = false;
        boolean escaped = false;
        int arrayDepth = 1;
        int objectDepth = 0;
        int objectStart = -1;

        for (int i = arrayStart + 1; i < json.length(); i++) {
            char current = json.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == '"') {
                    inString = false;
                }
                continue;
            }
            if (current == '"') {
                inString = true;
            } else if (current == '[') {
                arrayDepth++;
            } else if (current == ']') {
                if (arrayDepth == 1 && objectDepth == 0) {
                    return Collections.unmodifiableMap(prices);
                }
                arrayDepth--;
            } else if (current == '{') {
                if (objectDepth == 0) {
                    objectStart = i;
                }
                objectDepth++;
            } else if (current == '}') {
                objectDepth--;
                if (objectDepth < 0) {
                    throw new IOException("La respuesta JSON de ESIOS está mal formada.");
                }
                if (objectDepth == 0) {
                    parseValueObject(json.substring(objectStart, i + 1), prices);
                }
            }
        }
        throw new IOException("El array 'values' de la respuesta JSON está incompleto.");
    }

    private static void parseValueObject(String valueObject, Map<Instant, BigDecimal> prices)
            throws IOException {
        String dateTime = firstGroup(DATETIME_PATTERN, valueObject);
        if (dateTime == null) {
            dateTime = firstGroup(DATETIME_UTC_PATTERN, valueObject);
        }
        Matcher valueMatcher = VALUE_PATTERN.matcher(valueObject);
        if (dateTime == null || !valueMatcher.find()) {
            throw new IOException("Un punto horario de ESIOS no contiene 'datetime'/'datetime_utc' y 'value'.");
        }

        String valueText = valueMatcher.group(1) != null
                ? valueMatcher.group(1)
                : valueMatcher.group(2);
        try {
            Instant instant = OffsetDateTime.parse(dateTime).toInstant();
            BigDecimal pricePerKwh = new BigDecimal(valueText).divide(THOUSAND);
            prices.put(instant, pricePerKwh);
        } catch (DateTimeParseException | NumberFormatException exception) {
            throw new IOException("Punto horario de ESIOS con fecha o precio no válido.", exception);
        }
    }

    private static String firstGroup(Pattern pattern, String value) {
        Matcher matcher = pattern.matcher(value);
        return matcher.find() ? matcher.group(1) : null;
    }
}
