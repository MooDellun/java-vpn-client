package org.example;

import com.google.gson.JsonObject;

public final class RelayServer {

    private final String host;
    private final int port;
    private final String protocol;

    // 아직 실행하지 않는 원본 연결 정보입니다.
    private final JsonObject sourceSettings;

    public RelayServer(JsonObject node) {
        host = node.get("server").getAsString();
        port = node.get("server_port").getAsInt();
        protocol = node.get("type").getAsString();

        if (host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalArgumentException("잘못된 서버 주소 또는 포트");
        }

        sourceSettings = node.deepCopy();
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public String protocol() {
        return protocol;
    }

    public JsonObject connectionSettings() {
        // 외부에서 내부 데이터를 직접 변경하지 못하게 복사합니다.
        return sourceSettings.deepCopy();
    }

    @Override
    public String toString() {
        // 비밀번호, UUID 등의 인증 정보는 화면에 표시하지 않습니다.
        return protocol + " | " + host + ":" + port;
    }
}