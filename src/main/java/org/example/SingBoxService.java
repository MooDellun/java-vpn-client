package org.example;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public class SingBoxService {

    private final Path executable =
            Path.of("tools", "sing-box.exe").toAbsolutePath();

    public String getVersion() throws IOException, InterruptedException {
        if (!Files.isRegularFile(executable)) {
            throw new IOException(
                    "sing-box.exe를 찾을 수 없습니다: " + executable
            );
        }

        Process process = new ProcessBuilder(
                executable.toString(),
                "version"
        )
                .redirectErrorStream(true)
                .start();

        try {
            boolean finished = process.waitFor(5, TimeUnit.SECONDS);

            if (!finished) {
                throw new IOException("sing-box 응답 시간이 초과됐습니다.");
            }

            String output = new String(
                    process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8
            );

            if (process.exitValue() != 0) {
                throw new IOException("sing-box 실행 실패:\n" + output);
            }

            return output;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
    public void checkConfig(RelayServer server)
            throws IOException, InterruptedException {

        if (!Files.isRegularFile(executable)) {
            throw new IOException("tools/sing-box.exe를 찾을 수 없습니다.");
        }

        var config = ProxyConfigFactory.create(server);

        Path runtime = Path.of("runtime");
        Files.createDirectories(runtime);

        Path configFile = Files.createTempFile(
                runtime, "relay-check-", ".json"
        );

        Process process = null;

        try {
            Files.writeString(
                    configFile,
                    config.toString(),
                    StandardCharsets.UTF_8
            );

            process = new ProcessBuilder(
                    executable.toString(),
                    "check",
                    "-c",
                    configFile.toAbsolutePath().toString()
            )
                    // 설정에 들어 있는 인증 정보가 로그로 노출되지 않게 합니다.
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();

            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                throw new IOException("설정 검사 시간이 초과됐습니다.");
            }

            if (process.exitValue() != 0) {
                throw new IOException(
                        "sing-box가 설정을 거부했습니다. 다른 서버를 선택해주세요."
                );
            }
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }

            Files.deleteIfExists(configFile);
        }
    }
    public String testRelayIp(RelayServer server)
            throws IOException, InterruptedException {

        // 먼저 설정 형식을 검사합니다.
        checkConfig(server);

        // 사용 가능한 로컬 포트를 고릅니다.
        int localPort;
        try (ServerSocket reservation = new ServerSocket()) {
            reservation.bind(
                    new InetSocketAddress("127.0.0.1", 0)
            );
            localPort = reservation.getLocalPort();
        }

        var config = ProxyConfigFactory.create(server);

        config.getAsJsonArray("inbounds")
                .get(0).getAsJsonObject()
                .addProperty("listen_port", localPort);

        Path runtime = Path.of("runtime");
        Files.createDirectories(runtime);

        Path configFile = Files.createTempFile(
                runtime, "relay-test-", ".json"
        );

        Process process = null;
        Thread shutdownHook = null;
        HttpClient proxyClient = null;

        try {
            Files.writeString(
                    configFile,
                    config.toString(),
                    StandardCharsets.UTF_8
            );

            process = new ProcessBuilder(
                    executable.toString(),
                    "run",
                    "-c",
                    configFile.toAbsolutePath().toString()
            )
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();

            // 테스트 도중 프로그램을 닫아도 엔진을 종료합니다.
            Process runningProcess = process;

            shutdownHook = new Thread(() -> {
                runningProcess.destroyForcibly();

                try {
                    Files.deleteIfExists(configFile);
                } catch (IOException ignored) {
                }
            }, "relay-test-cleanup");

            Runtime.getRuntime().addShutdownHook(shutdownHook);

            // 로컬 프록시가 준비될 때까지 최대 5초 기다립니다.
            boolean ready = false;
            long deadline = System.nanoTime()
                    + TimeUnit.SECONDS.toNanos(5);

            while (System.nanoTime() < deadline) {
                if (!process.isAlive()) {
                    throw new IOException(
                            "통신 엔진이 종료됐습니다. 다른 서버로 시도해주세요."
                    );
                }

                try (Socket socket = new Socket()) {
                    socket.connect(
                            new InetSocketAddress("127.0.0.1", localPort),
                            200
                    );
                    ready = true;
                    break;
                } catch (IOException e) {
                    Thread.sleep(100);
                }
            }

            if (!ready) {
                throw new IOException("로컬 프록시 시작 시간이 초과됐습니다.");
            }

            // 이 클라이언트의 요청만 sing-box로 보냅니다.
            proxyClient = HttpClient.newBuilder()
                    .proxy(ProxySelector.of(
                            new InetSocketAddress("127.0.0.1", localPort)
                    ))
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.ipify.org"))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();

            HttpResponse<String> response = proxyClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString()
            );

            if (response.statusCode() != 200) {
                throw new IOException(
                        "IP 조회 서버 응답 오류: HTTP " + response.statusCode()
                );
            }

            String ip = response.body().trim();

            // 예상하지 못한 응답을 IP로 표시하지 않습니다.
            String[] parts = ip.split("\\.", -1);

            if (parts.length != 4) {
                throw new IOException("올바른 IPv4 응답을 받지 못했습니다.");
            }

            for (String part : parts) {
                if (!part.matches("[0-9]{1,3}")
                        || Integer.parseInt(part) > 255) {
                    throw new IOException("올바른 IPv4 응답을 받지 못했습니다.");
                }
            }

            return ip;
        } finally {
            if (proxyClient != null) {
                proxyClient.shutdownNow();
            }

            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                process.onExit().join();
            }

            try {
                Files.deleteIfExists(configFile);
            } finally {
                if (shutdownHook != null) {
                    try {
                        Runtime.getRuntime().removeShutdownHook(shutdownHook);
                    } catch (IllegalStateException ignored) {
                        // JVM 종료 중에는 등록된 정리 작업이 처리합니다.
                    }
                }
            }
        }
    }
}