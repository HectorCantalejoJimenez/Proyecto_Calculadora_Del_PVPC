package es.dam2.sostenibilidad.pvpc;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Properties;

public final class ConfigLoader {
    private static final Path DEFAULT_CONFIG_PATH = Path.of("config", "config.properties");
    private static final Path DEFAULT_LOCAL_CONFIG_PATH = Path.of("config", "local.properties");

    private final String esiosBaseUrl;
    private final int esiosIndicatorPvpc;
    private final int esiosGeoId;
    private final String esiosApiToken;
    private final ZoneId timezone;
    private final BigDecimal potenciaP1Kw;
    private final BigDecimal potenciaP2Kw;
    private final int periodoDias;
    private final BigDecimal potenciaP1PrecioDia;
    private final BigDecimal potenciaP2PrecioDia;
    private final BigDecimal bonoSocialPrecioDia;
    private final BigDecimal contadorAlquilerPrecioDia;
    private final BigDecimal impuestoIeePorcentaje;
    private final BigDecimal impuestoIvaPorcentaje;
    private final BigDecimal impuestoIgicPorcentaje;
    private final BigDecimal impuestoIpsiCeutaPorcentaje;
    private final BigDecimal impuestoIpsiMelillaPorcentaje;
    private final boolean ieeMinimoActivado;
    private final BigDecimal ieeMinimoEurosMwh;

    private ConfigLoader(Properties properties, Properties localProperties) {
        esiosBaseUrl = required(properties, "esios.base.url");
        esiosIndicatorPvpc = integer(properties, "esios.indicator.pvpc");
        esiosGeoId = integer(properties, "esios.geo.id");
        esiosApiToken = resolveApiToken(localProperties);
        timezone = zoneId(properties, "app.timezone");
        potenciaP1Kw = decimal(properties, "potencia.p1.kw");
        potenciaP2Kw = decimal(properties, "potencia.p2.kw");
        periodoDias = integer(properties, "periodo.dias");
        potenciaP1PrecioDia = decimal(properties, "potencia.p1.precio.dia");
        potenciaP2PrecioDia = decimal(properties, "potencia.p2.precio.dia");
        bonoSocialPrecioDia = decimal(properties, "bono.social.precio.dia");
        contadorAlquilerPrecioDia = decimal(properties, "contador.alquiler.precio.dia");
        impuestoIeePorcentaje = decimal(properties, "impuesto.iee.porcentaje");
        impuestoIvaPorcentaje = decimal(properties, "impuesto.iva.porcentaje");
        impuestoIgicPorcentaje = decimal(properties, "impuesto.igic.porcentaje");
        impuestoIpsiCeutaPorcentaje = decimal(properties, "impuesto.ipsi.ceuta.porcentaje");
        impuestoIpsiMelillaPorcentaje = decimal(properties, "impuesto.ipsi.melilla.porcentaje");
        ieeMinimoActivado = optionalBoolean(properties, "impuesto.iee.minimo.activado", false);
        ieeMinimoEurosMwh = optionalDecimal(properties, "impuesto.iee.minimo.eur.mwh",
                BigDecimal.ONE);
    }

    private ConfigLoader(ConfigLoader source, String apiToken) {
        esiosBaseUrl = source.esiosBaseUrl;
        esiosIndicatorPvpc = source.esiosIndicatorPvpc;
        esiosGeoId = source.esiosGeoId;
        esiosApiToken = apiToken;
        timezone = source.timezone;
        potenciaP1Kw = source.potenciaP1Kw;
        potenciaP2Kw = source.potenciaP2Kw;
        periodoDias = source.periodoDias;
        potenciaP1PrecioDia = source.potenciaP1PrecioDia;
        potenciaP2PrecioDia = source.potenciaP2PrecioDia;
        bonoSocialPrecioDia = source.bonoSocialPrecioDia;
        contadorAlquilerPrecioDia = source.contadorAlquilerPrecioDia;
        impuestoIeePorcentaje = source.impuestoIeePorcentaje;
        impuestoIvaPorcentaje = source.impuestoIvaPorcentaje;
        impuestoIgicPorcentaje = source.impuestoIgicPorcentaje;
        impuestoIpsiCeutaPorcentaje = source.impuestoIpsiCeutaPorcentaje;
        impuestoIpsiMelillaPorcentaje = source.impuestoIpsiMelillaPorcentaje;
        ieeMinimoActivado = source.ieeMinimoActivado;
        ieeMinimoEurosMwh = source.ieeMinimoEurosMwh;
    }

    public static ConfigLoader load() throws IOException {
        return load(DEFAULT_CONFIG_PATH, DEFAULT_LOCAL_CONFIG_PATH);
    }

    public static ConfigLoader load(Path path) throws IOException {
        Path absolutePath = path.toAbsolutePath().normalize();
        return load(absolutePath, absolutePath.getParent().resolve("local.properties"));
    }

    private static ConfigLoader load(Path configPath, Path localConfigPath) throws IOException {
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(configPath)) {
            properties.load(input);
        }

        Properties localProperties = new Properties();
        if (Files.exists(localConfigPath)) {
            try (InputStream input = Files.newInputStream(localConfigPath)) {
                localProperties.load(input);
            }
        }
        return new ConfigLoader(properties, localProperties);
    }

    private static String resolveApiToken(Properties localProperties) {
        String environmentToken = System.getenv("ESIOS_API_TOKEN");
        if (environmentToken != null && !environmentToken.isBlank()) {
            return environmentToken.trim();
        }
        String localToken = localProperties.getProperty("esios.api.token");
        return localToken == null || localToken.isBlank() ? null : localToken.trim();
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "Falta la clave obligatoria '" + key + "' en config/config.properties");
        }
        return value.trim();
    }

    private static BigDecimal decimal(Properties properties, String key) {
        String value = required(properties, key);
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Valor decimal no válido para la clave '" + key + "': " + value, exception);
        }
    }

    private static BigDecimal optionalDecimal(
            Properties properties, String key, BigDecimal defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Valor decimal no válido para la clave '" + key + "'.", exception);
        }
    }

    private static boolean optionalBoolean(Properties properties, String key, boolean defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        if ("true".equalsIgnoreCase(value.trim())) {
            return true;
        }
        if ("false".equalsIgnoreCase(value.trim())) {
            return false;
        }
        throw new IllegalArgumentException(
                "Valor booleano no válido para la clave '" + key + "'.");
    }

    private static int integer(Properties properties, String key) {
        String value = required(properties, key);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Valor entero no válido para la clave '" + key + "': " + value, exception);
        }
    }

    private static ZoneId zoneId(Properties properties, String key) {
        String value = required(properties, key);
        try {
            return ZoneId.of(value);
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException(
                    "Zona horaria no válida para la clave '" + key + "': " + value, exception);
        }
    }

    public String getEsiosBaseUrl() {
        return esiosBaseUrl;
    }

    public int getEsiosIndicatorPvpc() {
        return esiosIndicatorPvpc;
    }

    public int getEsiosGeoId() {
        return esiosGeoId;
    }

    public String getEsiosApiToken() {
        return esiosApiToken;
    }

    public ConfigLoader withEsiosApiToken(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("El token de ESIOS no puede estar vacío.");
        }
        return new ConfigLoader(this, token.strip());
    }

    public ZoneId getTimezone() {
        return timezone;
    }

    public BigDecimal getPotenciaP1Kw() {
        return potenciaP1Kw;
    }

    public BigDecimal getPotenciaP2Kw() {
        return potenciaP2Kw;
    }

    public int getPeriodoDias() {
        return periodoDias;
    }

    public BigDecimal getPotenciaP1PrecioDia() {
        return potenciaP1PrecioDia;
    }

    public BigDecimal getPotenciaP2PrecioDia() {
        return potenciaP2PrecioDia;
    }

    public BigDecimal getBonoSocialPrecioDia() {
        return bonoSocialPrecioDia;
    }

    public BigDecimal getContadorAlquilerPrecioDia() {
        return contadorAlquilerPrecioDia;
    }

    public BigDecimal getImpuestoIeePorcentaje() {
        return impuestoIeePorcentaje;
    }

    public BigDecimal getImpuestoIvaPorcentaje() {
        return impuestoIvaPorcentaje;
    }

    public BigDecimal getImpuestoIgicPorcentaje() {
        return impuestoIgicPorcentaje;
    }

    public BigDecimal getImpuestoIpsiCeutaPorcentaje() {
        return impuestoIpsiCeutaPorcentaje;
    }

    public BigDecimal getImpuestoIpsiMelillaPorcentaje() {
        return impuestoIpsiMelillaPorcentaje;
    }

    public boolean isIeeMinimoActivado() {
        return ieeMinimoActivado;
    }

    public BigDecimal getIeeMinimoEurosMwh() {
        return ieeMinimoEurosMwh;
    }
}
