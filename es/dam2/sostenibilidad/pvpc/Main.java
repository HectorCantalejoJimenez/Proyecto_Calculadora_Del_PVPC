package es.dam2.sostenibilidad.pvpc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Scanner;

public final class Main {
    private static final Path DEFAULT_INPUT_PATH =
            Path.of("datos", "consumo-ejemplo-enero-2026.csv");

    private Main() {
    }

    public static void main(String[] args) {
        try (Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8)) {
            ejecutar(args, scanner);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.err.println("La consulta a ESIOS fue interrumpida.");
            System.exit(1);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            System.err.println("Error: " + exception.getMessage());
            System.exit(1);
        }
    }

    private static void ejecutar(String[] args, Scanner scanner)
            throws IOException, InterruptedException {
        ConfigLoader config = ConfigLoader.load();
        Path rutaEntrada = obtenerRutaEntrada(args);
        Path rutaCsv = convertirEntradaSiEsNecesario(rutaEntrada, config);
        List<ConsumoCsvReader.RegistroConsumo> consumos =
                new ConsumoCsvReader(config).leer(rutaCsv);
        if (consumos.isEmpty()) {
            throw new IllegalArgumentException("El CSV no contiene registros de consumo.");
        }

        String nombre = pedirTextoObligatorio(scanner, "Nombre del titular: ");
        String apellidos = pedirTextoObligatorio(scanner, "Apellidos del titular: ");
        ZonaFiscal zona = pedirZona(scanner);

        LocalDate fechaInicio = consumos.stream()
                .map(consumo -> consumo.instante().atZone(config.getTimezone()).toLocalDate())
                .min(LocalDate::compareTo)
                .orElseThrow();
        LocalDate fechaFin = consumos.stream()
                .map(consumo -> consumo.instante().atZone(config.getTimezone()).toLocalDate())
                .max(LocalDate::compareTo)
                .orElseThrow();

        var precios = new EsiosClient(config).getHourlyPrices(fechaInicio, fechaFin);
        var datosFactura = new FacturaCalculator.DatosFactura(
                nombre,
                apellidos,
                zona,
                rutaCsv,
                ZonedDateTime.now(config.getTimezone()));
        FacturaCalculator.Factura factura =
                new FacturaCalculator(config).calcular(consumos, precios, datosFactura);

        RegistroFacturas registro = new RegistroFacturas();
        registro.registrar(factura);
        Path csvCalculado = registro.registrarDetalle(factura);
        new InformePrinter().imprimir(factura);
        System.out.println("CSV de cálculo: " + csvCalculado.toAbsolutePath().normalize());
    }

    private static Path obtenerRutaEntrada(String[] args) throws IOException {
        Path path = DEFAULT_INPUT_PATH;
        if (args.length > 0) {
            if (args[0].isBlank()) {
                throw new IllegalArgumentException("La ruta del fichero no puede estar vacía.");
            }
            path = Path.of(args[0]);
        }
        validarEntrada(path);
        return path;
    }

    private static Path convertirEntradaSiEsNecesario(Path rutaEntrada, ConfigLoader config)
            throws IOException {
        String nombre = rutaEntrada.getFileName().toString().toLowerCase();
        if (nombre.endsWith(".xlsx") || nombre.endsWith(".xlsm")) {
            Path convertido = new XlsxToCsvConverter(config.getTimezone())
                    .convertir(rutaEntrada);
            System.out.println("Excel convertido a CSV: " + convertido);
            return convertido;
        }
        if (nombre.endsWith(".xls")) {
            throw new IOException(
                    "El formato .xls no está soportado. Guarda el fichero como .xlsx.");
        }
        return rutaEntrada;
    }

    private static void validarEntrada(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IOException("El fichero no existe o no es un archivo: " + path);
        }
        if (Files.size(path) == 0) {
            throw new IOException("El fichero está vacío: " + path);
        }
    }

    private static String pedirTextoObligatorio(Scanner scanner, String prompt) {
        while (true) {
            System.out.print(prompt);
            if (!scanner.hasNextLine()) {
                throw new IllegalStateException("No se recibió el dato solicitado.");
            }
            String value = scanner.nextLine().strip().replaceAll("\\s+", " ");
            if (!value.trim().isEmpty()) {
                return value;
            }
            System.out.println("El valor no puede estar vacío; inténtalo de nuevo.");
        }
    }

    private static ZonaFiscal pedirZona(Scanner scanner) {
        while (true) {
            System.out.print("Zona (" + ZonaFiscal.zonasPermitidas() + "): ");
            if (!scanner.hasNextLine()) {
                throw new IllegalStateException("No se recibió una zona fiscal.");
            }
            String input = scanner.nextLine();
            Optional<ZonaFiscal> zona = ZonaFiscal.parse(input);
            if (zona.isPresent()) {
                return zona.orElseThrow();
            }
            System.out.println("Zona no válida. Opciones: " + ZonaFiscal.zonasPermitidas() + ".");
        }
    }
}
