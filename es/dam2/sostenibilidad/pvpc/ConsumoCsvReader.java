package es.dam2.sostenibilidad.pvpc;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class ConsumoCsvReader {
    private static final String HEADER = "fecha_hora,consumo_kwh";

    private final ZoneId zoneId;

    public ConsumoCsvReader(ConfigLoader config) {
        this.zoneId = Objects.requireNonNull(config, "config").getTimezone();
    }

    public List<RegistroConsumo> leer(Path archivoCsv) throws IOException {
        Objects.requireNonNull(archivoCsv, "archivoCsv");
        if (!Files.isRegularFile(archivoCsv)) {
            throw new IOException("El CSV no existe o no es un archivo: " + archivoCsv);
        }
        if (Files.size(archivoCsv) == 0) {
            throw new IOException("El CSV está vacío: " + archivoCsv);
        }

        List<RegistroConsumo> registros = new ArrayList<>();

        try (BufferedReader reader = Files.newBufferedReader(archivoCsv, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null || !HEADER.equals(header.replace("\uFEFF", "").trim())) {
                throw new IllegalArgumentException(
                        "Cabecera CSV no válida en '" + archivoCsv + "'. Se esperaba: " + HEADER);
            }

            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }

                String[] columns = line.split(",", -1);
                if (columns.length != 2) {
                    throw invalidRow(archivoCsv, lineNumber, "se esperaban 2 columnas");
                }

                String dateTimeValue = columns[0].trim();
                String consumptionValue = columns[1].trim();
                try {
                    OffsetDateTime fechaHoraOriginal = OffsetDateTime.parse(dateTimeValue);
                    var fechaHoraNormalizada = fechaHoraOriginal.atZoneSameInstant(zoneId);
                    BigDecimal consumoKwh = new BigDecimal(consumptionValue);
                    registros.add(new RegistroConsumo(
                            fechaHoraNormalizada.toInstant(), fechaHoraOriginal, consumoKwh));
                } catch (DateTimeParseException | NumberFormatException exception) {
                    throw invalidRow(archivoCsv, lineNumber,
                            "fecha_hora o consumo_kwh no válido", exception);
                }
            }
        }

        registros.sort(Comparator.comparing(RegistroConsumo::instante));
        return List.copyOf(registros);
    }

    private static IllegalArgumentException invalidRow(Path archivoCsv, int lineNumber, String reason) {
        return new IllegalArgumentException(
                "Fila " + lineNumber + " no válida en '" + archivoCsv + "': " + reason);
    }

    private static IllegalArgumentException invalidRow(
            Path archivoCsv, int lineNumber, String reason, RuntimeException cause) {
        return new IllegalArgumentException(
                "Fila " + lineNumber + " no válida en '" + archivoCsv + "': " + reason, cause);
    }

    public record RegistroConsumo(
            Instant instante,
            OffsetDateTime fechaHoraOriginal,
            BigDecimal consumoKwh) {
    }
}
