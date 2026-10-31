package org.example;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Set;

public class ProxyConfigFactory {

    public static JsonObject create(RelayServer server) {
        if (!"shadowsocks".equals(server.protocol())) {
            throw new IllegalArgumentException(
                    "이번 단계에서는 shadowsocks 서버를 선택해주세요."
            );
        }

        JsonObject source = server.connectionSettings();

        String method = requiredString(source, "method");
        String password = requiredString(source, "password");

        Set<String> supportedMethods = Set.of(
                "aes-128-gcm",
                "aes-256-gcm",
                "chacha20-ietf-poly1305",
                "2022-blake3-aes-128-gcm",
                "2022-blake3-aes-256-gcm",
                "2022-blake3-chacha20-poly1305"
        );

        if (!supportedMethods.contains(method)) {
            throw new IllegalArgumentException(
                    "현재 지원하지 않는 암호화 방식입니다." + method
            );
        }

        if (source.has("plugin")) {
            throw new IllegalArgumentException(
                    "외부 플러그인이 필요한 서버는 제외합니다."
            );
        }

        // 내려받은 설정 전체를 실행하지 않고 필요한 항목만 만듭니다.
        JsonObject outbound = new JsonObject();
        outbound.addProperty("type", "shadowsocks");
        outbound.addProperty("tag", "relay");
        outbound.addProperty("server", server.host());
        outbound.addProperty("server_port", server.port());
        outbound.addProperty("method", method);
        outbound.addProperty("password", password);

        JsonArray outbounds = new JsonArray();
        outbounds.add(outbound);

        JsonObject inbound = new JsonObject();
        inbound.addProperty("type", "mixed");
        inbound.addProperty("tag", "local-proxy");
        inbound.addProperty("listen", "127.0.0.1");
        inbound.addProperty("listen_port", 17890);

        JsonArray inbounds = new JsonArray();
        inbounds.add(inbound);

        JsonObject route = new JsonObject();
        route.addProperty("final", "relay");

        JsonObject log = new JsonObject();
        log.addProperty("level", "warn");

        JsonObject config = new JsonObject();
        config.add("log", log);
        config.add("inbounds", inbounds);
        config.add("outbounds", outbounds);
        config.add("route", route);

        return config;
    }

    private static String requiredString(JsonObject object, String key) {
        if (!object.has(key)
                || !object.get(key).isJsonPrimitive()
                || !object.get(key).getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(
                    "필수 서버 정보가 없습니다: " + key
            );
        }

        String value = object.get(key).getAsString();

        if (value.isBlank()) {
            throw new IllegalArgumentException(
                    "서버 정보가 비어 있습니다: " + key
            );
        }

        return value;
    }
    public static JsonObject createGameConfig(RelayServer server)
            throws java.net.UnknownHostException {

        // 기존 Shadowsocks 설정 검증을 그대로 사용합니다.
        JsonObject config = create(server);

        JsonObject relay = config.getAsJsonArray("outbounds")
                .get(0).getAsJsonObject();

        // TUN 활성화 전에 중계 서버의 IPv4 주소를 확정합니다.
        String relayIp = java.util.Arrays.stream(
                        java.net.InetAddress.getAllByName(server.host())
                )
                .filter(address -> address instanceof java.net.Inet4Address)
                .map(java.net.InetAddress::getHostAddress)
                .findFirst()
                .orElseThrow(() -> new java.net.UnknownHostException(
                        "중계 서버의 IPv4 주소를 찾지 못했습니다."
                ));

        relay.addProperty("server", relayIp);

        JsonObject direct = new JsonObject();
        direct.addProperty("type", "direct");
        direct.addProperty("tag", "direct");

        config.getAsJsonArray("outbounds").add(direct);

        JsonObject tun = new JsonObject();
        tun.addProperty("type", "tun");
        tun.addProperty("tag", "game-tun");
        tun.addProperty("interface_name", "JavaGameVPN");
        tun.addProperty("mtu", 1400);
        tun.addProperty("auto_route", true);
        tun.addProperty("strict_route", false);

        // 첫 테스트에서는 기존 시스템 DNS를 유지합니다.
        tun.addProperty("dns_mode", "disabled");

        JsonArray addresses = new JsonArray();
        addresses.add("172.29.255.1/30");
        addresses.add("fdfe:dcba:9876::1/126");
        tun.add("address", addresses);

        JsonArray inbounds = new JsonArray();
        inbounds.add(tun);
        config.add("inbounds", inbounds);

        // 사설 주소로 가는 통신은 직접 연결합니다.
        JsonObject privateRule = new JsonObject();
        privateRule.addProperty("ip_is_private", true);
        privateRule.addProperty("action", "route");
        privateRule.addProperty("outbound", "direct");

        JsonObject gameRule = new JsonObject();

        JsonArray processes = new JsonArray();
        processes.add("MapleStory.exe");
        processes.add("nexon_client.exe");

        gameRule.add("process_name", processes);
        gameRule.addProperty("action", "route");
        gameRule.addProperty("outbound", "relay");

        JsonArray rules = new JsonArray();
        rules.add(privateRule);
        rules.add(gameRule);

        JsonObject route = new JsonObject();
        route.addProperty("auto_detect_interface", true);
        route.addProperty("final", "direct");
        route.add("rules", rules);

        config.add("route", route);

        // 게임 통신이 relay로 나가는지 확인할 때 사용합니다.
        config.getAsJsonObject("log").addProperty("level", "info");

        return config;
    }
}