package es.dam2.sostenibilidad.pvpc;

import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;

public final class RegistroFacturas {
    private static final String HEADER = String.join(",",
            "fecha_emision",
            "titular_nombre",
            "titular_apellidos",
            "zona",
            "archivo_csv",
            "dias_facturados",
            "consumo_total_kwh",
            "energia",
            "potencia_p1",
            "potencia_p2",
            "bono_social",
            "iee",
            "alquiler_contador",
            "base_imponible",
            "impuesto_indirecto_tipo",
            "impuesto_indirecto_porcentaje",
            "impuesto_indirecto",
            "total_factura");
    private static final String DETAIL_HEADER = String.join(",",
            "fecha_hora",
            "consumo_kwh",
            "precio_kwh",
            "importe");

    private final Path archivoRegistro;

    public RegistroFacturas() {
        this(Path.of("registro_facturas", "registro_facturas.csv"));
    }

    public RegistroFacturas(Path archivoRegistro) {
        this.archivoRegistro = Objects.requireNonNull(archivoRegistro, "archivoRegistro");
    }

    public synchronized void registrar(FacturaCalculator.Factura factura) throws IOException {
        Objects.requireNonNull(factura, "factura");
        Path parent = archivoRegistro.toAbsolutePath().normalize().getParent();
        Files.createDirectories(parent);

        boolean writeHeader = !Files.exists(archivoRegistro) || Files.size(archivoRegistro) == 0;
        try (BufferedWriter writer = Files.newBufferedWriter(
                archivoRegistro,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND)) {
            if (writeHeader) {
                writer.write(HEADER);
                writer.newLine();
            }
            writer.write(toCsvRow(factura));
            writer.newLine();
        }
    }

    public synchronized Path registrarDetalle(FacturaCalculator.Factura factura)
            throws IOException {
        Objects.requireNonNull(factura, "factura");
        Path detalle = archivoRegistro.toAbsolutePath().normalize()
                .getParent()
                .resolve("factura_calculada.csv");
        Files.createDirectories(detalle.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(
                detalle,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            writer.write(DETAIL_HEADER);
            writer.newLine();
            for (FacturaCalculator.DetalleHora hora : factura.detalleEnergia()) {
                List<String> values = List.of(
                        hora.instante().toString(),
                        hora.consumoKwh().stripTrailingZeros().toPlainString(),
                        decimal(hora.precioKwh()),
                        currency(hora.importe()));
                writer.write(values.stream()
                        .map(RegistroFacturas::escapeCsv)
                        .reduce((first, second) -> first + "," + second)
                        .orElseThrow());
                writer.newLine();
            }
        }
        return detalle;
    }

    private static String toCsvRow(FacturaCalculator.Factura factura) {
        List<String> values = List.of(
                factura.fechaEmision().toString(),
                factura.nombre(),
                factura.apellidos(),
                factura.zona().nombreVisible(),
                factura.archivoCsvOrigen(),
                Integer.toString(factura.diasFacturados()),
                factura.consumoTotalKwh().stripTrailingZeros().toPlainString(),
                currency(factura.terminoEnergia()),
                currency(factura.terminoPotenciaP1()),
                currency(factura.terminoPotenciaP2()),
                currency(factura.bonoSocial()),
                currency(factura.iee()),
                currency(factura.alquilerContador()),
                currency(factura.baseImpuestoIndirecto()),
                factura.nombreImpuestoIndirecto(),
                factura.porcentajeImpuestoIndirecto().toPlainString(),
                currency(factura.impuestoIndirecto()),
                currency(factura.totalFactura()));
        return values.stream()
                .map(RegistroFacturas::escapeCsv)
                .reduce((first, second) -> first + "," + second)
                .orElseThrow();
    }

    private static String currency(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String escapeCsv(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
