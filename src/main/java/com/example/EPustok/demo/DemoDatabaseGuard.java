package com.example.EPustok.demo;

import java.util.Locale;
import java.util.Set;

/**
 * Keeps demo accounts out of hosted databases. A JDBC URL is accepted only when every host in it is localhost,
 * 127.0.0.1 or the Docker compose service "db". Anything that cannot be read with certainty is refused, including
 * query parameters outside a short list, because the PostgreSQL driver lets parameters such as PGHOST, service or
 * socketFactory redirect the connection.
 */
final class DemoDatabaseGuard {
    private static final String PREFIX = "jdbc:postgresql://";
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "db");
    private static final Set<String> HARMLESS_PARAMETERS = Set.of("applicationname", "connecttimeout",
            "currentschema", "loggerlevel", "rewritebatchedinserts", "sockettimeout", "sslmode", "tcpkeepalive");

    private DemoDatabaseGuard() {}

    static boolean isLocal(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith(PREFIX)) {
            return false;
        }
        String rest = jdbcUrl.substring(PREFIX.length());
        int query = rest.indexOf('?');
        String location = query < 0 ? rest : rest.substring(0, query);
        int slash = location.indexOf('/');
        if (slash < 0) {
            return false;
        }
        // The limit -1 keeps empty entries, so "localhost," is refused instead of silently trimmed.
        for (String address : location.substring(0, slash).split(",", -1)) {
            String host = address.replaceFirst(":\\d{1,5}$", "");
            if (!LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        if (query >= 0) {
            for (String parameter : rest.substring(query + 1).split("&")) {
                int equals = parameter.indexOf('=');
                String name = equals < 0 ? parameter : parameter.substring(0, equals);
                if (!name.isEmpty() && !HARMLESS_PARAMETERS.contains(name.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The message never repeats the URL: it can carry credentials. */
    static void requireLocal(String jdbcUrl) {
        if (!isLocal(jdbcUrl)) {
            throw new IllegalStateException("The \"demo\" profile is refused: demo data may only be written to a "
                    + "database on localhost, 127.0.0.1 or the compose service \"db\". Nothing was written. "
                    + "Remove \"demo\" from SPRING_PROFILES_ACTIVE.");
        }
    }
}
