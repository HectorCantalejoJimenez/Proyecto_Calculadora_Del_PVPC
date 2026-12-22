package es.dam2.sostenibilidad.pvpc;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class FacturaCalculator {
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final MathContext CALCULATION_CONTEXT = MathContext.DECIMAL128;

    private final ConfigLoader config;

    public FacturaCalculator(ConfigLoader config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public Factura calcular(
            List<ConsumoCsvReader.RegistroConsumo> consumos,
            Map<Instant, BigDecimal> preciosPorHora,
            DatosFactura datosFactura) {
        Objects.requireNonNull(consumos, "consumos");
        Objects.requireNonNull(preciosPorHora, "preciosPorHora");
        Objects.requireNonNull(datosFactura, "datosFactura");
        if (config.getPeriodoDias() < 0) {
            throw new IllegalArgumentException("periodo.dias no puede ser negativo.");
        }

        BigDecimal consumoTotalKwh = ZERO;
        BigDecimal terminoEnergia = ZERO;
        Set<LocalDate> diasDelCsv = new HashSet<>();
        List<DetalleHora> detalleEnergia = new ArrayList<>();
        List<Instant> horasSinPrecio = new ArrayList<>();
        ZoneId zoneId = config.getTimezone();

        for (ConsumoCsvReader.RegistroConsumo consumo : consumos) {
            Instant instante = consumo.instante();
            BigDecimal precioKwh = preciosPorHora.get(instante);
            if (precioKwh == null) {
                horasSinPrecio.add(instante);
                continue;
            }

            BigDecimal importeHora = consumo.consumoKwh()
                    .multiply(precioKwh, CALCULATION_CONTEXT);
            consumoTotalKwh = consumoTotalKwh.add(consumo.consumoKwh());
            terminoEnergia = terminoEnergia.add(importeHora);
            diasDelCsv.add(instante.atZone(zoneId).toLocalDate());
            detalleEnergia.add(new DetalleHora(
                    instante, consumo.consumoKwh(), precioKwh, importeHora));
        }

        if (!horasSinPrecio.isEmpty()) {
            String horas = horasSinPrecio.stream()
                    .map(DateTimeFormatter.ISO_INSTANT::format)
                    .reduce((first, second) -> first + ", " + second)
                    .orElse("");
            throw new IllegalArgumentException(
                    "Faltan precios de ESIOS para estas horas; no se puede completar la factura: " + horas);
        }

        int diasFacturados = config.getPeriodoDias() > 0
                ? config.getPeriodoDias()
                : diasDelCsv.size();
        BigDecimal dias = BigDecimal.valueOf(diasFacturados);

        BigDecimal terminoPotenciaP1 = config.getPotenciaP1Kw()
                .multiply(config.getPotenciaP1PrecioDia(), CALCULATION_CONTEXT)
                .multiply(dias, CALCULATION_CONTEXT);
        BigDecimal terminoPotenciaP2 = config.getPotenciaP2Kw()
                .multiply(config.getPotenciaP2PrecioDia(), CALCULATION_CONTEXT)
                .multiply(dias, CALCULATION_CONTEXT);
        BigDecimal bonoSocial = config.getBonoSocialPrecioDia()
                .multiply(dias, CALCULATION_CONTEXT);
        BigDecimal alquilerContador = config.getContadorAlquilerPrecioDia()
                .multiply(dias, CALCULATION_CONTEXT);

        BigDecimal baseIee = terminoEnergia.add(terminoPotenciaP1).add(terminoPotenciaP2);
        BigDecimal iee = baseIee
                .multiply(config.getImpuestoIeePorcentaje(), CALCULATION_CONTEXT)
                .divide(ONE_HUNDRED, CALCULATION_CONTEXT);
        if (config.isIeeMinimoActivado()) {
            BigDecimal ieeMinimo = consumoTotalKwh
                    .multiply(config.getIeeMinimoEurosMwh(), CALCULATION_CONTEXT)
                    .divide(THOUSAND, CALCULATION_CONTEXT);
            iee = iee.max(ieeMinimo);
        }
        BigDecimal baseImpuestoIndirecto = terminoEnergia
                .add(terminoPotenciaP1)
                .add(terminoPotenciaP2)
                .add(bonoSocial)
                .add(iee)
                .add(alquilerContador);
        BigDecimal porcentajeIndirecto =
                datosFactura.zona().porcentajeImpuestoIndirecto(config);
        BigDecimal impuestoIndirecto = baseImpuestoIndirecto
                .multiply(porcentajeIndirecto, CALCULATION_CONTEXT)
                .divide(ONE_HUNDRED, CALCULATION_CONTEXT);
        BigDecimal totalFactura = baseImpuestoIndirecto.add(impuestoIndirecto);

        detalleEnergia.sort(Comparator.comparing(DetalleHora::instante));
        return new Factura(
                datosFactura.fechaEmision(),
                datosFactura.nombre(),
                datosFactura.apellidos(),
                datosFactura.zona(),
                datosFactura.archivoCsvOrigen().toAbsolutePath().normalize().toString(),
                consumoTotalKwh,
                diasFacturados,
                List.copyOf(detalleEnergia),
                terminoEnergia,
                terminoPotenciaP1,
                terminoPotenciaP2,
                bonoSocial,
                alquilerContador,
                baseImpuestoIndirecto,
                iee,
                datosFactura.zona().nombreImpuestoIndirecto(),
                porcentajeIndirecto,
                impuestoIndirecto,
                totalFactura);
    }

    public record DatosFactura(
            String nombre,
            String apellidos,
            ZonaFiscal zona,
            Path archivoCsvOrigen,
            ZonedDateTime fechaEmision) {
        public DatosFactura {
            Objects.requireNonNull(nombre, "nombre");
            Objects.requireNonNull(apellidos, "apellidos");
            Objects.requireNonNull(zona, "zona");
            Objects.requireNonNull(archivoCsvOrigen, "archivoCsvOrigen");
            Objects.requireNonNull(fechaEmision, "fechaEmision");
        }
    }

    public record DetalleHora(
            Instant instante,
            BigDecimal consumoKwh,
            BigDecimal precioKwh,
            BigDecimal importe) {
    }

    public record Factura(
            ZonedDateTime fechaEmision,
            String nombre,
            String apellidos,
            ZonaFiscal zona,
            String archivoCsvOrigen,
            BigDecimal consumoTotalKwh,
            int diasFacturados,
            List<DetalleHora> detalleEnergia,
            BigDecimal terminoEnergia,
            BigDecimal terminoPotenciaP1,
            BigDecimal terminoPotenciaP2,
            BigDecimal bonoSocial,
            BigDecimal alquilerContador,
            BigDecimal baseImpuestoIndirecto,
            BigDecimal iee,
            String nombreImpuestoIndirecto,
            BigDecimal porcentajeImpuestoIndirecto,
            BigDecimal impuestoIndirecto,
            BigDecimal totalFactura) {
        public Factura {
            detalleEnergia = List.copyOf(detalleEnergia);
        }
    }
}
