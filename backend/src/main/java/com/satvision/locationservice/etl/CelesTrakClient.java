package com.satvision.locationservice.etl;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.satvision.locationservice.config.SatVisionProperties;

/**
 * ETL extract step. Source: CelesTrak GP API (https://celestrak.org/NORAD/elements/), free and keyless.
 * CelesTrak asks clients not to download the same group more often than every 2 hours, so the
 * default schedule is every 6 hours. A bundled sample in {@code resources/fallback/{group}.tle} covers
 * offline demos and network or CORS trouble.
 */
@Component
public class CelesTrakClient {

    private static final Logger log = LoggerFactory.getLogger(CelesTrakClient.class);

    private final SatVisionProperties.Source cfg;
    private final HttpClient http;

    public CelesTrakClient(SatVisionProperties props) {
        this.cfg = props.source();
        this.http = HttpClient.newBuilder()
                .connectTimeout(cfg.timeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Fetch the TLE text for a group, or throw with a readable message. */
    public String fetchGroup(String group) throws IOException, InterruptedException {
        URI uri = URI.create(cfg.baseUrl() + "?GROUP=" + group + "&FORMAT=tle");
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(cfg.timeout())
                .header("User-Agent", cfg.userAgent())
                .GET()
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) {
            throw new IOException("CelesTrak HTTP " + res.statusCode() + " for group " + group);
        }
        log.info("Fetched group {} from CelesTrak ({} bytes)", group, res.body().length());
        return res.body();
    }

    /** Bundled sample TLEs for a group, if one exists. */
    public Optional<String> fallbackGroup(String group) {
        ClassPathResource r = new ClassPathResource("fallback/" + group + ".tle");
        if (!r.exists()) {
            return Optional.empty();
        }
        try (InputStream in = r.getInputStream()) {
            return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
