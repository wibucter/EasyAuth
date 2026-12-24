package xyz.nikitacartes.easyauth.integrations;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static xyz.nikitacartes.easyauth.EasyAuth.extendedConfig;
import static xyz.nikitacartes.easyauth.utils.EasyLogger.LogDebug;

public class MojangApi {
    private static final Map<String, UUID> UUID_CACHE = new ConcurrentHashMap<>();

    public static boolean isValidUsername(String username) throws IOException {
        LogDebug("Checking player " + username + " for premium status");
        HttpsURLConnection httpsURLConnection = (HttpsURLConnection) URI.create(extendedConfig.mojangApiSettings.url + username).toURL().openConnection();
        httpsURLConnection.setRequestMethod("GET");
        httpsURLConnection.setConnectTimeout(extendedConfig.mojangApiSettings.connectionTimeout);
        httpsURLConnection.setReadTimeout(extendedConfig.mojangApiSettings.readTimeout);

        int response = httpsURLConnection.getResponseCode();
        if (response == HttpURLConnection.HTTP_OK) {
            // Player has a Mojang account
            httpsURLConnection.disconnect();
            LogDebug("Player " + username + " has a Mojang account");

            return true;
        } else if (response == HttpURLConnection.HTTP_NO_CONTENT || response == HttpURLConnection.HTTP_NOT_FOUND) {
            // Player doesn't have a Mojang account
            httpsURLConnection.disconnect();
            LogDebug("Player " + username + " doesn't have a Mojang account");

            return false;
        }

        LogDebug("Unexpected response code " + response + " for player " + username);
        throw new IOException("Unexpected response code " + response + " for player " + username);
    }

    /**
     * UUID of the Mojang account with this nickname, or null when there is no such account.
     * With allow-case-insensitive-username=true, a nickname in a different letter case is a different nickname.
     */
    public static UUID getUuid(String username) throws IOException {
        return getUuidFrom(extendedConfig.mojangApiSettings.url, username);
    }

    public static UUID resolveAlternativeUuid(String username) {
        for (String url : extendedConfig.mojangApiSettings.alternativeUrls) {
            if (url == null || url.isBlank()) {
                continue;
            }
            try {
                UUID uuid = getUuidFrom(url, username);
                if (uuid != null) {
                    return uuid;
                }
            } catch (IOException e) {
                LogDebug("Alternative auth provider " + url + " failed for " + username + ": " + e.getMessage());
            }
        }
        return null;
    }

    public static UUID getUuidWithAlternativeAuth(String username) throws IOException {
        UUID mojangUuid = getUuid(username);
        if (mojangUuid != null) {
            return mojangUuid;
        }
        return resolveAlternativeUuid(username);
    }

    private static UUID getUuidFrom(String baseUrl, String username) throws IOException {
        String key = extendedConfig.allowCaseInsensitiveUsername
                ? baseUrl + "|" + username
                : baseUrl + "|" + username.toLowerCase(Locale.ENGLISH);
        UUID cached = UUID_CACHE.get(key);
        if (cached != null) {
            LogDebug("Player " + username + " has UUID (cached): " + cached);
            return cached;
        }

        HttpsURLConnection httpsURLConnection = (HttpsURLConnection) URI.create(baseUrl + username).toURL().openConnection();
        httpsURLConnection.setRequestMethod("GET");
        httpsURLConnection.setConnectTimeout(extendedConfig.mojangApiSettings.connectionTimeout);
        httpsURLConnection.setReadTimeout(extendedConfig.mojangApiSettings.readTimeout);

        try {
            int response = httpsURLConnection.getResponseCode();
            if (response == HttpURLConnection.HTTP_OK) {
                String responseBody = new String(httpsURLConnection.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

                // Extract UUID and name from the response body
                JsonElement element;
                try {
                    element = JsonParser.parseString(responseBody);
                } catch (RuntimeException e) {
                    throw new IOException("Invalid JSON response for player " + username, e);
                }
                if (!element.isJsonObject()) {
                    throw new IOException("Invalid JSON response for player " + username);
                }
                JsonObject json = element.getAsJsonObject();
                JsonElement idElement = json.get("id");
                JsonElement nameElement = json.get("name");
                if (idElement == null || !idElement.isJsonPrimitive() || nameElement == null || !nameElement.isJsonPrimitive()) {
                    throw new IOException("Missing id or name in response for player " + username);
                }

                String uuidString = idElement.getAsString();
                String name = nameElement.getAsString();
                LogDebug("Player " + username + " has UUID: " + uuidString);
                if (extendedConfig.allowCaseInsensitiveUsername && !name.equals(username)) {
                    LogDebug("Player " + username + " has a different letter case than the Mojang account " + name);
                    return null;
                }
                if (!extendedConfig.allowCaseInsensitiveUsername && !name.equalsIgnoreCase(username)) {
                    LogDebug("Player " + username + " does not match account name " + name);
                    return null;
                }

                UUID uuid = parseUuid(uuidString);
                UUID_CACHE.put(key, uuid);
                return uuid;
            } else if (response == HttpURLConnection.HTTP_NO_CONTENT || response == HttpURLConnection.HTTP_NOT_FOUND) {
                LogDebug("Player " + username + " not found");
                return null;
            }
            LogDebug("Unexpected response code " + response + " for player " + username);
            throw new IOException("Unexpected response code " + response + " for player " + username);
        } finally {
            httpsURLConnection.disconnect();
        }
    }

    private static UUID parseUuid(String uuidString) throws IOException {
        String normalized = uuidString.length() == 32 && uuidString.indexOf('-') == -1
                ? uuidString.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5")
                : uuidString;
        try {
            return UUID.fromString(normalized);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid UUID format: " + uuidString, e);
        }
    }
}
