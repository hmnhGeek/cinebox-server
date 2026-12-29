import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** A provider for the tests. The searched title says how it should behave. */
public class Provider {

    public static void main(String[] args) throws Exception {
        String request = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        count();

        if (request.contains("\"op\":\"check\"")) {
            answer("{\"ok\":true}");
        } else if (request.contains("\"op\":\"details\"")) {
            answer("{\"movie\":{\"id\":\"42\",\"title\":\"A Film\\u000b\",\"year\":1999,"
                    + "\"runtime\":90,\"genres\":[\"Drama\"],"
                    + "\"actors\":[{\"name\":\"Someone\",\"role\":\"Somebody\"}],"
                    + "\"unknownField\":1,\"tagline\":\"\"}}");
        } else if (has(request, "crash")) {
            System.err.println("boom " + request);
            System.exit(3);
        } else if (has(request, "slow")) {
            Thread.sleep(60_000);
        } else if (has(request, "garbage")) {
            answer("not json");
        } else if (has(request, "huge")) {
            answer("x".repeat(3 * 1024 * 1024));
        } else if (has(request, "rate")) {
            answer("{\"error\":{\"code\":\"RATE_LIMITED\",\"retryAfterSeconds\":60}}");
        } else if (has(request, "brief")) {
            answer("{\"error\":{\"code\":\"RATE_LIMITED\",\"retryAfterSeconds\":1}}");
        } else if (has(request, "badyear")) {
            answer("{\"results\":[{\"id\":\"1\",\"title\":\"X\",\"year\":\"soon\"}]}");
        } else if (has(request, "badid")) {
            answer("{\"results\":[{\"id\":\"../up\",\"title\":\"X\"}]}");
        } else if (has(request, "env")) {
            String seen = System.getenv().containsKey("USERNAME") ? "leaked" : "clean";
            answer("{\"results\":[{\"id\":\"1\",\"title\":\"" + seen + "\"}]}");
        } else {
            boolean key = request.contains("\"apiKey\":\"s3cret\"");
            boolean studio = request.contains("\"studio\"");
            answer("{\"results\":[{\"id\":\"42\",\"title\":\"千と千尋\",\"year\":1999,"
                    + "\"overview\":\"key=" + key + " studio=" + studio + "\","
                    + "\"poster\":\"https://example.org/p.jpg\"}]}");
        }
    }

    private static boolean has(String request, String title) {
        return request.contains("\"title\":\"" + title + "\"");
    }

    private static void answer(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        System.out.write(bytes, 0, bytes.length);
        System.out.flush();
    }

    /* One line per run, so a test can see whether it ran at all. */
    private static void count() throws IOException {
        Path data = Path.of(System.getenv("CINEBOX_PROVIDER_DATA_DIR"));
        Files.writeString(data.resolve("runs"), "x",
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }
}
