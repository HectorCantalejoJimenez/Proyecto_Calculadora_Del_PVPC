package es.dam2.sostenibilidad.pvpc;

import java.io.Console;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Scanner;

public final class Main {
    private static final Path INPUT_DIRECTORY = Path.of("Inserte aqui su archivo");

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
        ConfigLoader loadedConfig = ConfigLoader.load();
        ConfigLoader config = loadedConfig.getEsiosApiToken() == null
                ? loadedConfig.withEsiosApiToken(pedirToken(scanner))
                : loadedConfig;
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

        var fechaInicio = consumos.stream()
                .map(consumo -> consumo.instante().atZone(config.getTimezone()).toLocalDate())
                .min(LocalDate::compareTo)
                .orElseThrow();
        var fechaFin = consumos.stream()
                .map(consumo -> consumo.instante().atZone(config.getTimezone()).toLocalDate())
                .max(LocalDate::compareTo)
                .orElseThrow();

        var precios = new EsiosClient(config).getHourlyPrices(fechaInicio, fechaFin);
        var datosFactura = new FacturaCalculator.DatosFactura(
                nombre,
                apellidos,
                zona,
                rutaEntrada,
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
        if (args.length > 0) {
            if (args[0].isBlank()) {
                throw new IllegalArgumentException("La ruta del fichero no puede estar vacía.");
            }
            Path path = Path.of(args[0]);
            validarEntrada(path);
            validarFormatoEntrada(path);
            return path;
        }

        Files.createDirectories(INPUT_DIRECTORY);
        List<Path> candidates;
        try (var files = Files.list(INPUT_DIRECTORY)) {
            candidates = files
                    .filter(Files::isRegularFile)
                    .filter(Main::esFormatoAdmitido)
                    .sorted(Comparator.comparing(path ->
                            path.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (candidates.isEmpty()) {
            throw new IOException("No hay ningún archivo CSV, XLSX o XLSM en la carpeta '"
                    + INPUT_DIRECTORY + "'.");
        }
        if (candidates.size() > 1) {
            String filenames = candidates.stream()
                    .map(path -> path.getFileName().toString())
                    .reduce((first, second) -> first + ", " + second)
                    .orElseThrow();
            throw new IOException("Hay varios archivos de consumo en '" + INPUT_DIRECTORY
                    + "': " + filenames + ". Deja solo el archivo que quieras facturar.");
        }
        Path path = candidates.get(0);
        validarEntrada(path);
        return path;
    }

    private static boolean esFormatoAdmitido(Path path) {
        String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return filename.endsWith(".csv")
                || filename.endsWith(".xlsx")
                || filename.endsWith(".xlsm");
    }

    private static String pedirToken(Scanner scanner) {
        Console console = System.console();
        while (true) {
            System.out.print("Token de ESIOS: ");
            char[] token = console == null
                    ? leerTokenDesdeScanner(scanner)
                    : console.readPassword();
            if (token == null) {
                throw new IllegalStateException("No se recibió el token de ESIOS.");
            }
            try {
                String value = new String(token).strip();
                if (!value.isEmpty()) {
                    return value;
                }
                System.out.println("El token no puede estar vacío; inténtalo de nuevo.");
            } finally {
                java.util.Arrays.fill(token, '\0');
            }
        }
    }

    private static char[] leerTokenDesdeScanner(Scanner scanner) {
        if (!scanner.hasNextLine()) {
            return null;
        }
        return scanner.nextLine().toCharArray();
    }

    private static Path convertirEntradaSiEsNecesario(Path rutaEntrada, ConfigLoader config)
            throws IOException {
        String nombre = rutaEntrada.getFileName().toString().toLowerCase(Locale.ROOT);
        if (nombre.endsWith(".xlsx") || nombre.endsWith(".xlsm")) {
            String nombreBase = rutaEntrada.getFileName().toString()
                    .replaceFirst("(?i)\\.(xlsx|xlsm)$", "");
            Path convertido = new XlsxToCsvConverter(config.getTimezone()).convertir(
                    rutaEntrada,
                    Path.of("cache", "entradas", nombreBase + "-convertido.csv"));
            System.out.println("Excel convertido a CSV en caché: " + convertido);
            return convertido;
        }
        if (nombre.endsWith(".xls")) {
            throw new IOException(
                    "El formato .xls no está soportado. Guarda el fichero como .xlsx.");
        }
        return rutaEntrada;
    }

    private static void validarFormatoEntrada(Path path) throws IOException {
        String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (filename.endsWith(".xls")) {
            throw new IOException(
                    "El formato Excel .xls no está soportado. Guarda el fichero como .xlsx.");
        }
        if (!esFormatoAdmitido(path)) {
            throw new IOException("Formato no soportado. Usa un archivo .csv, .xlsx o .xlsm.");
        }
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
            String value = Normalizer.normalize(
                    scanner.nextLine().strip().replaceAll("\\s+", " "),
                    Normalizer.Form.NFC);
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
