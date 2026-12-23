import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

public class LinkChecker {
    static final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10)).build();
    static final Pattern LINK = Pattern.compile("href=[\"']([^\"']+)[\"']");
    static final Semaphore limit = new Semaphore(5);   // be gentle on the server

    public static void main(String[] args) throws Exception {
        URI start = URI.create(args[0]);
        Set<URI> seen = new HashSet<>(Set.of(start));
        List<URI> level = List.of(start);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            while (!level.isEmpty()) {
                var tasks = level.stream()
                        .map(u -> (Callable<List<URI>>) () -> check(u, start.getHost()))
                        .toList();
                List<URI> next = new ArrayList<>();
                for (var result : pool.invokeAll(tasks)) {
                    for (URI link : result.get()) {
                        if (seen.size() < 100 && seen.add(link)) next.add(link);
                    }
                }
                level = next;
            }
        }
        System.out.println("Checked " + seen.size() + " links");
    }

    static List<URI> check(URI url, String host) throws InterruptedException {
        List<URI> found = new ArrayList<>();
        limit.acquire();
        try {
            var request = HttpRequest.newBuilder(url)
                    .timeout(Duration.ofSeconds(15)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() >= 400) {
                System.out.println("BROKEN " + response.statusCode() + " " + url);
            } else if (host.equalsIgnoreCase(response.uri().getHost())) {
                Matcher m = LINK.matcher(response.body());
                while (m.find()) add(found, response.uri(), m.group(1));
            }
        } catch (java.io.IOException | IllegalArgumentException e) {
            System.out.println("FAILED " + url);
        } finally {
            limit.release();
        }
        return found;
    }

    static void add(List<URI> found, URI base, String href) {
        try {
            URI link = base.resolve(href.split("#", 2)[0]);
            if (link.getScheme().startsWith("http")) found.add(link);
        } catch (IllegalArgumentException e) {
            System.out.println("BAD LINK " + href);
        }
    }
}