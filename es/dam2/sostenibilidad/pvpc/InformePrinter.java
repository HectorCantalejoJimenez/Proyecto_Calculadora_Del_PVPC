package es.dam2.sostenibilidad.pvpc;

import java.io.PrintStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

public final class InformePrinter {
    private final PrintStream output;

    public InformePrinter() {
        this(System.out);
    }

    public InformePrinter(PrintStream output) {
        this.output = Objects.requireNonNull(output, "output");
    }

    public void imprimir(FacturaCalculator.Factura factura) {
        Objects.requireNonNull(factura, "factura");
        output.println("========== FACTURA ELÉCTRICA PVPC (2.0TD) ==========");
        output.println("Fecha de emisión: " + factura.fechaEmision().format(
                DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss z", Locale.forLanguageTag("es-ES"))));
        output.println("Titular: " + factura.nombre() + " " + factura.apellidos());
        output.println("Zona: " + factura.zona().nombreVisible());
        output.println("Consumo total: " + formatQuantity(factura.consumoTotalKwh()) + " kWh");
        output.println("Días facturados: " + factura.diasFacturados());
        output.println("Término de energía (suma horaria): " + formatAmount(factura.terminoEnergia()));
        output.println("Detalle horario (consumo × precio = importe horario):");
        output.println("  Cada importe horario se muestra redondeado; el término total usa precisión completa.");
        DateTimeFormatter hourFormatter =
                DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss XXX", Locale.ROOT);
        for (FacturaCalculator.DetalleHora detalle : factura.detalleEnergia()) {
            String hora = detalle.instante().atZone(factura.fechaEmision().getZone())
                    .format(hourFormatter);
            output.println("  " + hora + " | "
                    + formatQuantity(detalle.consumoKwh()) + " kWh × "
                    + formatRate(detalle.precioKwh()) + " €/kWh = "
                    + formatAmount(detalle.importe()));
        }
        output.println("Término de potencia P1: " + formatAmount(factura.terminoPotenciaP1()));
        output.println("Término de potencia P2: " + formatAmount(factura.terminoPotenciaP2()));
        output.println("Bono social: " + formatAmount(factura.bonoSocial()));
        output.println("Alquiler de contador: " + formatAmount(factura.alquilerContador()));
        output.println("Subtotal sin impuestos: " + formatAmount(factura.subtotalSinImpuestos()));
        output.println("IEE: " + formatAmount(factura.iee()));
        output.println(factura.nombreImpuestoIndirecto() + " ("
                + formatRate(factura.porcentajeImpuestoIndirecto()) + "%): "
                + formatAmount(factura.impuestoIndirecto()));
        output.println("CSV origen: " + factura.archivoCsvOrigen());
        output.println("TOTAL FACTURA: " + formatAmount(factura.totalFactura()));
        output.println("====================================================");
    }

    private static String formatAmount(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',') + " €";
    }

    private static String formatRate(BigDecimal rate) {
        return rate.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static String formatQuantity(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
