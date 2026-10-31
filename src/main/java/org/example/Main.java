package org.example;

import javafx.scene.control.ScrollPane;

import javafx.application.Platform;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import javafx.scene.control.ComboBox;

import javafx.concurrent.ScheduledService;
import javafx.concurrent.Task;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;



public class Main extends Application {

    private boolean demoConnected = false;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Override
    public void start(Stage stage) {
        Label title = new Label("내 VPN 클라이언트");
        title.setStyle("-fx-font-size: 24px; -fx-font-weight: bold;");

        Label notice = new Label("화면 테스트 모드");
        Label status = new Label("상태: 연결 안 됨");

        Button connectButton = new Button("연결 시뮬레이션");
        connectButton.setMaxWidth(Double.MAX_VALUE);

        TextArea log = new TextArea();
        log.setEditable(false);
        log.setWrapText(true);
        log.setPrefRowCount(8);
        log.appendText("프로그램을 시작했습니다.\n");

        connectButton.setOnAction(event -> {
            demoConnected = !demoConnected;

            if (demoConnected) {
                status.setText("상태: 연결됨 (시뮬레이션)");
                connectButton.setText("연결 해제 시뮬레이션");
                log.appendText("[데모] 연결 상태로 변경했습니다.\n");
            } else {
                status.setText("상태: 연결 안 됨");
                connectButton.setText("연결 시뮬레이션");
                log.appendText("[데모] 연결을 해제했습니다.\n");
            }
        });
        Label ipLabel = new Label("현재 공인 IPv4: 미확인");
        Button ipButton = new Button("내 IP 확인");

        ipButton.setOnAction(event -> {
            ipButton.setDisable(true);
            ipLabel.setText("현재 공인 IPv4: 조회 중...");
            log.appendText("[IP] 조회를 시작합니다.\n");

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.ipify.org"))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .whenComplete((response, error) -> {
                        Platform.runLater(() -> {
                            ipButton.setDisable(false);

                            if (error != null) {
                                ipLabel.setText("현재 공인 IPv4: 조회 실패");
                                log.appendText(
                                        "[IP] 조회 실패: 인터넷 연결을 확인해주세요.\n"
                                );
                                return;
                            }

                            if (response.statusCode() != 200) {
                                ipLabel.setText("현재 공인 IPv4: 조회 실패");
                                log.appendText(
                                        "[IP] 서버 응답 오류: HTTP "
                                                + response.statusCode() + "\n"
                                );
                                return;
                            }

                            String ip = response.body().trim();
                            ipLabel.setText("현재 공인 IPv4: " + ip);
                            log.appendText("[IP] 조회가 완료됐습니다.\n");
                        });
                    });
        });
        SingBoxService singBoxService = new SingBoxService();
        Button engineButton = new Button("통신 엔진 확인");

        engineButton.setOnAction(event -> {
            engineButton.setDisable(true);
            log.appendText("[엔진] sing-box를 확인합니다.\n");

            Thread worker = new Thread(() -> {
                try {
                    String version = singBoxService.getVersion();

                    Platform.runLater(() -> {
                        log.appendText("[엔진] 실행 성공\n" + version + "\n");
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();

                    Platform.runLater(() -> {
                        log.appendText("[엔진] 확인 작업이 중단됐습니다.\n");
                    });
                } catch (Exception e) {
                    Platform.runLater(() -> {
                        log.appendText("[엔진] 오류: " + e.getMessage() + "\n");
                    });
                } finally {
                    Platform.runLater(() -> engineButton.setDisable(false));
                }
            }, "sing-box-version-check");

            worker.setDaemon(true);
            worker.start();
        });
        ComboBox<RelayServer> serverBox = new ComboBox<>();
        serverBox.setPromptText("서버 목록을 먼저 불러오세요");
        serverBox.setMaxWidth(Double.MAX_VALUE);

        Button loadServersButton = new Button("무료 서버 목록 불러오기");

        loadServersButton.setOnAction(event -> {
            loadServersButton.setDisable(true);
            serverBox.getItems().clear();
            log.appendText("[서버] 공개 미국 서버 목록을 조회합니다.\n");

            String address =
                    "https://raw.githubusercontent.com/"
                            + "Au1rxx/free-vpn-subscriptions/main/"
                            + "output/by-country/singbox-US.json";

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(address))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        if (response.statusCode() != 200) {
                            throw new IllegalStateException(
                                    "HTTP " + response.statusCode()
                            );
                        }

                        if (response.body().length() > 2_000_000) {
                            throw new IllegalStateException("서버 목록이 너무 큽니다.");
                        }

                        JsonObject document = JsonParser
                                .parseString(response.body())
                                .getAsJsonObject();

                        JsonArray outbounds = document.getAsJsonArray("outbounds");

                        if (outbounds == null || outbounds.size() > 5000) {
                            throw new IllegalStateException(
                                    "서버 목록 형식을 확인해주세요."
                            );
                        }

                        java.util.List<RelayServer> servers =
                                new java.util.ArrayList<>();

                        for (JsonElement element : outbounds) {
                            if (!element.isJsonObject()) {
                                continue;
                            }

                            JsonObject node = element.getAsJsonObject();

                            if (!node.has("server")
                                    || !node.has("server_port")
                                    || !node.has("type")) {
                                continue;
                            }

                            try {
                                RelayServer server = new RelayServer(node);

                                // 첫 연결 구현에서 사용할 프로토콜만 남깁니다.
                                if (!java.util.Set.of(
                                        "shadowsocks", "vless", "hysteria2"
                                ).contains(server.protocol())) {
                                    continue;
                                }
                                try {
                                    ProxyConfigFactory.create(server);
                                } catch (IllegalArgumentException e) {
                                    continue;
                                }
                                servers.add(server);
                            } catch (RuntimeException e) {
                                // 잘못된 항목 하나 때문에 전체 조회가 실패하지 않게 합니다.
                            }
                        }

                        return servers;
                    })
                    .whenComplete((servers, error) -> {
                        Platform.runLater(() -> {
                            loadServersButton.setDisable(false);

                            if (error != null) {
                                log.appendText(
                                        "[서버] 조회 실패: 네트워크 또는 "
                                                + "공개 목록 상태를 확인해주세요.\n"
                                );
                                return;
                            }

                            serverBox.getItems().setAll(servers);

                            if (!servers.isEmpty()) {
                                serverBox.getSelectionModel().selectFirst();
                            }

                            log.appendText(
                                    "[서버] 후보 " + servers.size()
                                            + "개를 불러왔습니다. 연결 검사는 아직입니다.\n"
                            );
                        });
                    });
        });
        Label latencyLabel = new Label("TCP 지연: 서버를 선택해주세요");

        ScheduledService<String> latencyService = new ScheduledService<>() {

            @Override
            protected Task<String> createTask() {
                // 화면의 선택값은 JavaFX 스레드에서 읽어둡니다.
                RelayServer selected = serverBox.getValue();

                return new Task<>() {
                    @Override
                    protected String call() {
                        if (selected == null) {
                            return "TCP 지연: 서버를 선택해주세요";
                        }

                        try {
                            // Hysteria2는 UDP 기반이라 TCP 검사로 판단하지 않습니다.
                            if ("hysteria2".equals(selected.protocol())) {
                                return "TCP 지연: 측정 대상 아님 (UDP 기반 서버)";
                            }

                            int port = selected.port();

                            // DNS 조회 시간은 측정에서 제외합니다.
                            InetAddress address = InetAddress.getByName(selected.host());

                            if (isCancelled()) {
                                return "";
                            }

                            try (Socket socket = new Socket()) {
                                long started = System.nanoTime();

                                socket.connect(
                                        new InetSocketAddress(address, port),
                                        1500
                                );

                                double milliseconds =
                                        (System.nanoTime() - started) / 1_000_000.0;

                                return String.format(
                                        java.util.Locale.ROOT,
                                        "TCP 지연: %.0f ms",
                                        milliseconds
                                );
                            }
                        } catch (java.net.SocketTimeoutException e) {
                            return "TCP 지연: 시간 초과";
                        } catch (java.net.UnknownHostException e) {
                            return "TCP 지연: 주소 조회 실패";
                        } catch (java.net.ConnectException e) {
                            return "TCP 지연: 연결 거부 또는 연결 실패";
                        } catch (Exception e) {
                            return "TCP 지연: 측정 실패";
                        }
                    }
                };
            }
        };

// 정상 응답 기준 약 3초마다 다시 측정합니다.
        latencyService.setPeriod(javafx.util.Duration.seconds(3));

        latencyService.setOnSucceeded(event -> {
            latencyLabel.setText(latencyService.getValue());
        });

        latencyService.setOnFailed(event -> {
            latencyLabel.setText("TCP 지연: 측정 오류");
        });

// 선택한 서버가 바뀌면 이전 측정을 취소하고 다시 시작합니다.
        serverBox.valueProperty().addListener((observable, previous, current) -> {
            if (current == null) {
                latencyService.cancel();
                latencyLabel.setText("TCP 지연: 서버를 선택해주세요");
                return;
            }

            latencyLabel.setText("TCP 지연: 측정 중...");
            latencyService.restart();
        });
        Button checkConfigButton = new Button("선택한 서버 설정 검사");

        checkConfigButton.setOnAction(event -> {
            RelayServer selected = serverBox.getValue();

            if (selected == null) {
                log.appendText("[검사] 서버를 먼저 선택해주세요.\n");
                return;
            }

            checkConfigButton.setDisable(true);
            log.appendText("[검사] 서버 설정을 확인합니다.\n");

            Thread worker = new Thread(() -> {
                try {
                    singBoxService.checkConfig(selected);

                    Platform.runLater(() -> log.appendText(
                            "[검사] 설정 검사 통과! 실제 연결은 아직입니다.\n"
                    ));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();

                    Platform.runLater(() -> log.appendText(
                            "[검사] 작업이 중단됐습니다.\n"
                    ));
                } catch (Exception e) {
                    Platform.runLater(() -> log.appendText(
                            "[검사] " + e.getMessage() + "\n"
                    ));
                } finally {
                    Platform.runLater(
                            () -> checkConfigButton.setDisable(false)
                    );
                }
            }, "relay-config-check");

            worker.setDaemon(true);
            worker.start();
        });
        Label relayIpLabel = new Label("중계 공인 IPv4: 미확인");
        Button relayTestButton = new Button("선택한 서버로 실제 IP 조회");

        relayTestButton.setOnAction(event -> {
            RelayServer selected = serverBox.getValue();

            if (selected == null) {
                log.appendText("[연결] 서버를 먼저 선택해주세요.\n");
                return;
            }

            relayTestButton.setDisable(true);
            serverBox.setDisable(true);
            loadServersButton.setDisable(true);

            relayIpLabel.setText("중계 공인 IPv4: 연결 테스트 중...");
            log.appendText("[연결] 선택한 서버로 IP 조회를 시도합니다.\n");

            Thread worker = new Thread(() -> {
                try {
                    String relayIp = singBoxService.testRelayIp(selected);

                    Platform.runLater(() -> {
                        relayIpLabel.setText("중계 공인 IPv4: " + relayIp);
                        log.appendText(
                                "[연결] 실제 중계 요청 성공! 테스트 연결을 종료했습니다.\n"
                        );
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();

                    Platform.runLater(() -> {
                        relayIpLabel.setText("중계 공인 IPv4: 테스트 중단");
                        log.appendText("[연결] 테스트가 중단됐습니다.\n");
                    });
                } catch (Exception e) {
                    Platform.runLater(() -> {
                        relayIpLabel.setText("중계 공인 IPv4: 조회 실패");
                        log.appendText(
                                "[연결] 실패: " + e.getClass().getSimpleName()
                                        + " — 다른 서버로 시도해주세요.\n"
                        );
                    });
                } finally {
                    Platform.runLater(() -> {
                        relayTestButton.setDisable(false);
                        serverBox.setDisable(false);
                        loadServersButton.setDisable(false);
                    });
                }
            }, "relay-ip-test");

            worker.setDaemon(true);
            worker.start();
        });
        Button gameConfigButton = new Button("게임용 연결 설정 만들기");

        gameConfigButton.setOnAction(event -> {
            RelayServer selected = serverBox.getValue();

            if (selected == null) {
                log.appendText("[게임] 서버를 먼저 선택해주세요.\n");
                return;
            }

            gameConfigButton.setDisable(true);

            Thread worker = new Thread(() -> {
                try {
                    var config = ProxyConfigFactory.createGameConfig(selected);

                    var directory = java.nio.file.Path.of("runtime");
                    java.nio.file.Files.createDirectories(directory);

                    var file = directory.resolve("game.json");

                    java.nio.file.Files.writeString(
                            file,
                            config.toString(),
                            java.nio.charset.StandardCharsets.UTF_8
                    );

                    Platform.runLater(() -> log.appendText(
                            "[게임] runtime/game.json 생성 완료\n"
                                    + "[게임] 아직 연결되지 않았습니다.\n"
                    ));
                } catch (Exception e) {
                    Platform.runLater(() -> log.appendText(
                            "[게임] 설정 생성 실패: "
                                    + e.getClass().getSimpleName() + "\n"
                    ));
                } finally {
                    Platform.runLater(
                            () -> gameConfigButton.setDisable(false)
                    );
                }
            }, "game-config-builder");

            worker.setDaemon(true);
            worker.start();
        });

        // 창을 닫으면 반복 측정을 중단합니다.
        stage.setOnHidden(event -> latencyService.cancel());
        VBox root = new VBox(
                16,
                title,
                notice,
                status,
                connectButton,
                ipLabel,
                ipButton,
                engineButton,
                loadServersButton,
                serverBox,
                latencyLabel,
                checkConfigButton,
                relayTestButton,
                relayIpLabel,
                gameConfigButton,
                log
        );
        root.setPadding(new Insets(24));

        stage.setTitle("Java VPN Client");
        stage.setScene(new Scene(root, 600, 760));
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}

