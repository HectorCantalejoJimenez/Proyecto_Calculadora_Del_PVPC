package es.dam2.sostenibilidad.pvpc;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;

public enum ZonaFiscal {
    PENINSULA("Península", "IVA"),
    BALEARES("Baleares", "IVA"),
    CANARIAS("Canarias", "IGIC"),
    CEUTA("Ceuta", "IPSI"),
    MELILLA("Melilla", "IPSI");

    private final String nombreVisible;
    private final String nombreImpuestoIndirecto;

    ZonaFiscal(String nombreVisible, String nombreImpuestoIndirecto) {
        this.nombreVisible = nombreVisible;
        this.nombreImpuestoIndirecto = nombreImpuestoIndirecto;
    }

    public String nombreVisible() {
        return nombreVisible;
    }

    public String nombreImpuestoIndirecto() {
        return nombreImpuestoIndirecto;
    }

    public BigDecimal porcentajeImpuestoIndirecto(ConfigLoader config) {
        return switch (this) {
            case PENINSULA, BALEARES -> config.getImpuestoIvaPorcentaje();
            case CANARIAS -> config.getImpuestoIgicPorcentaje();
            case CEUTA -> config.getImpuestoIpsiCeutaPorcentaje();
            case MELILLA -> config.getImpuestoIpsiMelillaPorcentaje();
        };
    }

    public static Optional<ZonaFiscal> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "peninsula" -> Optional.of(PENINSULA);
            case "baleares", "islas baleares" -> Optional.of(BALEARES);
            case "canarias", "canary islands", "islas canarias" -> Optional.of(CANARIAS);
            case "ceuta" -> Optional.of(CEUTA);
            case "melilla" -> Optional.of(MELILLA);
            default -> Optional.empty();
        };
    }

    public static String zonasPermitidas() {
        return "Península, Baleares, Canarias, Ceuta o Melilla";
    }
}
