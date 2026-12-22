package es.dam2.sostenibilidad.pvpc;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class XlsxToCsvConverter {
    private static final int MAX_XML_ENTRY_BYTES = 32 * 1024 * 1024;

    private final ZoneId zoneId;

    public XlsxToCsvConverter(ZoneId zoneId) {
        this.zoneId = Objects.requireNonNull(zoneId, "zoneId");
    }

    public Path convertir(Path archivoExcel) throws IOException {
        Objects.requireNonNull(archivoExcel, "archivoExcel");
        if (!Files.isRegularFile(archivoExcel)) {
            throw new IOException("El Excel no existe o no es un archivo: " + archivoExcel);
        }

        String nombre = archivoExcel.getFileName().toString();
        int extension = nombre.toLowerCase(Locale.ROOT).lastIndexOf(".");
        if (extension > 0) {
            nombre = nombre.substring(0, extension);
        }
        Path destino = archivoExcel.toAbsolutePath().normalize().getParent()
                .resolve(nombre + "-convertido.csv");
        return convertir(archivoExcel, destino);
    }

    public Path convertir(Path archivoExcel, Path archivoCsv) throws IOException {
        Objects.requireNonNull(archivoExcel, "archivoExcel");
        Objects.requireNonNull(archivoCsv, "archivoCsv");

        try (ZipFile zip = new ZipFile(archivoExcel.toFile())) {
            List<String> sharedStrings = leerSharedStrings(zip);
            List<List<String>> rows = leerPrimeraHoja(zip, sharedStrings);
            if (rows.isEmpty()) {
                throw new IOException("El archivo Excel no contiene datos.");
            }

            int headerRow = buscarCabecera(rows);
            if (headerRow < 0) {
                throw new IllegalArgumentException(
                        "No se encontró una cabecera válida de fecha y consumo en el Excel.");
            }

            List<String> headers = rows.get(headerRow);
            int dateColumn = buscarColumna(headers,
                    "fecha_hora", "fecha hora", "fecha", "datetime", "date");
            int timeColumn = buscarColumna(headers, "hora");
            int consumptionColumn = buscarColumna(headers,
                    "consumo_kwh", "consumo kwh", "consumo", "kwh");
            if (dateColumn < 0 || consumptionColumn < 0) {
                throw new IllegalArgumentException(
                        "El Excel debe contener columnas de fecha y consumo_kwh.");
            }

            Path destino = archivoCsv.toAbsolutePath().normalize();
            Path parent = destino.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (BufferedWriter writer = Files.newBufferedWriter(
                    destino,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                writer.write("fecha_hora,consumo_kwh");
                writer.newLine();

                for (int i = headerRow + 1; i < rows.size(); i++) {
                    List<String> row = rows.get(i);
                    String dateValue = valorCelda(row, dateColumn);
                    String timeValue = timeColumn >= 0 ? valorCelda(row, timeColumn) : "";
                    String consumptionValue = valorCelda(row, consumptionColumn);
                    if (dateValue.isBlank() || consumptionValue.isBlank()) {
                        continue;
                    }

                    String dateTime = normalizarFechaHora(dateValue, timeValue);
                    BigDecimal consumo;
                    try {
                        consumo = new BigDecimal(consumptionValue.replace(",", ".").trim());
                    } catch (NumberFormatException exception) {
                        throw new IllegalArgumentException(
                                "Consumo no válido en la fila " + (i + 1) + ": "
                                        + consumptionValue,
                                exception);
                    }
                    writer.write(dateTime + "," + consumo.stripTrailingZeros().toPlainString());
                    writer.newLine();
                }
            }
            return destino;
        }
    }

    private static List<String> leerSharedStrings(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry("xl/sharedStrings.xml");
        if (entry == null) {
            return List.of();
        }
        Element root = leerXml(zip, entry);
        NodeList items = root.getElementsByTagName("si");
        List<String> values = new ArrayList<>(items.getLength());
        for (int i = 0; i < items.getLength(); i++) {
            Element item = (Element) items.item(i);
            NodeList textNodes = item.getElementsByTagName("t");
            StringBuilder text = new StringBuilder();
            for (int j = 0; j < textNodes.getLength(); j++) {
                text.append(textNodes.item(j).getTextContent());
            }
            values.add(text.toString());
        }
        return values;
    }

    private static List<List<String>> leerPrimeraHoja(ZipFile zip, List<String> sharedStrings)
            throws IOException {
        ZipEntry entry = zip.getEntry("xl/worksheets/sheet1.xml");
        if (entry == null) {
            throw new IOException("El archivo Excel no contiene la hoja principal.");
        }
        Element root = leerXml(zip, entry);
        NodeList rowNodes = root.getElementsByTagName("row");
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < rowNodes.getLength(); i++) {
            Element rowElement = (Element) rowNodes.item(i);
            NodeList cellNodes = rowElement.getElementsByTagName("c");
            Map<Integer, String> rowMap = new HashMap<>();
            int maxColumn = -1;
            for (int j = 0; j < cellNodes.getLength(); j++) {
                Element cell = (Element) cellNodes.item(j);
                int column = columnaIndice(cell.getAttribute("r"));
                rowMap.put(column, valorCelda(cell, sharedStrings));
                maxColumn = Math.max(maxColumn, column);
            }
            List<String> row = new ArrayList<>();
            for (int column = 0; column <= maxColumn; column++) {
                row.add(rowMap.getOrDefault(column, ""));
            }
            rows.add(row);
        }
        return rows;
    }

    private static String valorCelda(Element cell, List<String> sharedStrings) {
        String type = cell.getAttribute("t");
        NodeList inlineNodes = cell.getElementsByTagName("t");
        if ("inlineStr".equals(type) && inlineNodes.getLength() > 0) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < inlineNodes.getLength(); i++) {
                text.append(inlineNodes.item(i).getTextContent());
            }
            return text.toString();
        }
        NodeList valueNodes = cell.getElementsByTagName("v");
        if (valueNodes.getLength() == 0) {
            return "";
        }
        String value = valueNodes.item(0).getTextContent();
        if ("s".equals(type)) {
            try {
                int index = Integer.parseInt(value);
                return index >= 0 && index < sharedStrings.size()
                        ? sharedStrings.get(index) : "";
            } catch (NumberFormatException exception) {
                return "";
            }
        }
        return value;
    }

    private static Element leerXml(ZipFile zip, ZipEntry entry) throws IOException {
        if (entry.getSize() > MAX_XML_ENTRY_BYTES) {
            throw new IOException("Una hoja del Excel supera el tamaño XML permitido.");
        }
        try (var input = zip.getInputStream(entry)) {
            byte[] xml = input.readNBytes(MAX_XML_ENTRY_BYTES + 1);
            if (xml.length > MAX_XML_ENTRY_BYTES) {
                throw new IOException("Una hoja del Excel supera el tamaño XML permitido.");
            }
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml)).getDocumentElement();
        } catch (Exception exception) {
            if (exception instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("No se pudo leer el contenido XML del Excel.", exception);
        }
    }

    private static int columnaIndice(String referencia) {
        String letras = referencia.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
        int index = 0;
        for (int i = 0; i < letras.length(); i++) {
            index = index * 26 + (letras.charAt(i) - 'A' + 1);
        }
        return index - 1;
    }

    private static int buscarCabecera(List<List<String>> rows) {
        for (int i = 0; i < rows.size(); i++) {
            List<String> headers = rows.get(i);
            int dateColumn = buscarColumna(headers,
                    "fecha_hora", "fecha hora", "fecha", "datetime", "date");
            int consumptionColumn = buscarColumna(headers,
                    "consumo_kwh", "consumo kwh", "consumo", "kwh");
            if (dateColumn >= 0 && consumptionColumn >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static int buscarColumna(List<String> headers, String... nombres) {
        for (int i = 0; i < headers.size(); i++) {
            String normalized = normalizarTexto(headers.get(i));
            for (String nombre : nombres) {
                if (normalized.equals(nombre) || normalized.contains(nombre)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String normalizarTexto(String value) {
        return value.strip().toLowerCase(Locale.ROOT)
                .replace("_", " ")
                .replaceAll("\\s+", " ");
    }

    private static String valorCelda(List<String> row, int index) {
        return index >= 0 && index < row.size() ? row.get(index).strip() : "";
    }

    private String normalizarFechaHora(String dateValue, String timeValue) {
        String normalized = dateValue.trim();
        if (!timeValue.isBlank()) {
            normalized = normalized + " " + timeValue.trim();
        }
        try {
            OffsetDateTime parsed = OffsetDateTime.parse(normalized);
            return parsed.atZoneSameInstant(zoneId).toOffsetDateTime().toString();
        } catch (DateTimeParseException ignored) {
        }
        try {
            ZonedDateTime parsed = ZonedDateTime.parse(normalized);
            return parsed.withZoneSameInstant(zoneId).toOffsetDateTime().toString();
        } catch (DateTimeParseException ignored) {
        }
        LocalDateTime localDateTime = parsearLocalDateTime(normalized);
        if (localDateTime == null) {
            if (timeValue.isBlank()) {
                try {
                    ZonedDateTime serial = parsearSerialExcel(normalized);
                    return serial.withZoneSameInstant(zoneId)
                            .toOffsetDateTime().toString();
                } catch (RuntimeException exception) {
                    throw new IllegalArgumentException(
                            "Fecha/hora no válida en Excel: " + normalized, exception);
                }
            }
            throw new IllegalArgumentException("Fecha/hora no válida en Excel: " + normalized);
        }
        return localDateTime.atZone(zoneId).toOffsetDateTime().toString();
    }

    private static LocalDateTime parsearLocalDateTime(String value) {
        DateTimeFormatter[] formatters = {
                DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm[:ss]",
                        Locale.forLanguageTag("es-ES")),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss]", Locale.ROOT),
                DateTimeFormatter.ISO_LOCAL_DATE_TIME
        };
        for (DateTimeFormatter formatter : formatters) {
            try {
                return LocalDateTime.parse(value, formatter);
            } catch (DateTimeParseException ignored) {
            }
        }
        for (DateTimeFormatter formatter : new DateTimeFormatter[] {
                DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.forLanguageTag("es-ES")),
                DateTimeFormatter.ISO_LOCAL_DATE }) {
            try {
                LocalDate date = LocalDate.parse(value, formatter);
                return date.atStartOfDay();
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private static ZonedDateTime parsearSerialExcel(String value) {
        double serial = Double.parseDouble(value.replace(",", ".").trim());
        long wholeDays = (long) Math.floor(serial);
        double fractionalDay = serial - wholeDays;
        LocalDate date = LocalDate.of(1899, 12, 30).plusDays(wholeDays);
        long nanos = (long) (fractionalDay * 86_400_000_000_000L);
        LocalTime time = LocalTime.ofNanoOfDay(nanos);
        return date.atTime(time).atZone(ZoneOffset.UTC);
    }
}
