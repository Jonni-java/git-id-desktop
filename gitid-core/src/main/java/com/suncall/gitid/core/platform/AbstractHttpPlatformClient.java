package com.suncall.gitid.core.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.suncall.gitid.core.security.SecretRedactor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared HTTP + JSON transport helper with redaction and uniform error handling for platform adapters.
 */
public abstract class AbstractHttpPlatformClient implements PlatformClient {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration UPLOAD_TIMEOUT = Duration.ofMinutes(10);

    protected final HttpClient httpClient;
    protected final ObjectMapper mapper;

    protected AbstractHttpPlatformClient() {
        this(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .proxy(ProxySelector.getDefault())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
    }

    protected AbstractHttpPlatformClient(HttpClient httpClient) {
        this.httpClient = httpClient;
        this.mapper = new ObjectMapper();
    }

    protected JsonNode sendJson(
            String method,
            String url,
            Map<String, String> headers,
            Object requestBody) throws IOException {
        HttpRequest.Builder builder = baseRequestBuilder(url, REQUEST_TIMEOUT, headers);
        if (requestBody != null) {
            String json = mapper.writeValueAsString(requestBody);
            builder.header("Content-Type", "application/json; charset=utf-8");
            builder.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return executeJsonRequest(builder.build());
    }

    protected JsonNode sendBinaryUpload(
            String url,
            Map<String, String> headers,
            Path file,
            String contentType) throws IOException {
        String effectiveContentType = (contentType == null || contentType.isBlank())
                ? "application/octet-stream"
                : contentType.trim();
        HttpRequest.Builder builder = baseRequestBuilder(url, UPLOAD_TIMEOUT, headers)
                .header("Content-Type", effectiveContentType)
                .POST(HttpRequest.BodyPublishers.ofFile(file));
        return executeJsonRequest(builder.build());
    }

    protected JsonNode sendMultipartFileUpload(
            String url,
            Map<String, String> headers,
            String fileFieldName,
            Path file,
            Map<String, String> extraFormFields) throws IOException {
        String boundary = "----GitIDBoundary" + UUID.randomUUID().toString().replace("-", "");
        String safeFileName = sanitizeHeaderValue(file.getFileName().toString());
        String safeFieldName = sanitizeHeaderValue(fileFieldName);
        Path bodyFile = Files.createTempFile("gitid-multipart-", ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(bodyFile)) {
                if (extraFormFields != null) {
                    for (Map.Entry<String, String> entry : extraFormFields.entrySet()) {
                        String partHeader = "--" + boundary + "\r\n"
                                + "Content-Disposition: form-data; name=\"" + sanitizeHeaderValue(entry.getKey()) + "\"\r\n\r\n"
                                + (entry.getValue() == null ? "" : entry.getValue()) + "\r\n";
                        out.write(partHeader.getBytes(StandardCharsets.UTF_8));
                    }
                }
                String fileHeader = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"" + safeFieldName + "\"; filename=\"" + safeFileName + "\"\r\n"
                        + "Content-Type: application/octet-stream\r\n\r\n";
                out.write(fileHeader.getBytes(StandardCharsets.UTF_8));
                try (InputStream in = Files.newInputStream(file)) {
                    in.transferTo(out);
                }
                String footer = "\r\n--" + boundary + "--\r\n";
                out.write(footer.getBytes(StandardCharsets.UTF_8));
            }
            HttpRequest.Builder builder = baseRequestBuilder(url, UPLOAD_TIMEOUT, headers)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofFile(bodyFile));
            return executeJsonRequest(builder.build());
        } finally {
            Files.deleteIfExists(bodyFile);
        }
    }

    private HttpRequest.Builder baseRequestBuilder(String url, Duration timeout, Map<String, String> headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("User-Agent", "GitID-Desktop/1.0");
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (v != null && !v.isEmpty()) {
                    builder.header(k, v);
                }
            });
        }
        return builder;
    }

    private JsonNode executeJsonRequest(HttpRequest request) throws IOException {
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                throw new PlatformHttpException(code, SecretRedactor.redact(
                        "HTTP " + code + " 调用失败 (" + platform().displayName() + "): " + abbreviate(response.body())));
            }
            if (response.body() == null || response.body().isBlank()) {
                return mapper.createObjectNode();
            }
            return mapper.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("平台 API 请求被中断: " + platform().displayName(), e);
        } catch (PlatformHttpException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("调用 " + platform().displayName() + " API 失败: " + SecretRedactor.redactThrowable(e), e);
        }
    }

    private static String sanitizeHeaderValue(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r", "").replace("\n", "").replace("\"", "_");
    }

    protected static String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    protected static String encodeRepoPath(RepoCoordinate repo) {
        return encodePathSegment(repo.owner()) + "/" + encodePathSegment(repo.repoName());
    }

    protected static String text(JsonNode node, String... keys) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && !child.isNull() && !child.isMissingNode()) {
                String v = child.asText("");
                if (!v.isBlank()) {
                    return v;
                }
            }
        }
        return "";
    }

    protected static long number(JsonNode node, String... keys) {
        if (node == null) {
            return 0L;
        }
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && child.canConvertToLong()) {
                return child.asLong();
            }
        }
        return 0L;
    }

    protected static List<JsonNode> arrayElements(JsonNode root) {
        List<JsonNode> list = new ArrayList<>();
        if (root != null && root.isArray()) {
            root.forEach(list::add);
        }
        return list;
    }

    protected static String tokenString(char[] token) {
        if (token == null || token.length == 0) {
            throw new IllegalArgumentException("未配置平台访问令牌（PAT），请先在账号设置中补充令牌");
        }
        String trimmed = new String(token).trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("平台访问令牌（PAT）不能为空白字符，请检查粘贴内容");
        }
        return trimmed;
    }

    protected static String trimBase(RepoCoordinate repo, String overrideBase) {
        String base = (overrideBase != null && !overrideBase.isBlank()) ? overrideBase : repo.apiBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    protected List<PlatformModels.PlatformInboxItem> parseStandardPullRequests(JsonNode root) {
        List<PlatformModels.PlatformInboxItem> items = new ArrayList<>();
        for (JsonNode pr : arrayElements(root)) {
            long num = number(pr, "number", "iid");
            String author = extractUserLogin(pr.get("user"));
            JsonNode head = pr.get("head");
            JsonNode base = pr.get("base");
            items.add(new PlatformModels.PlatformInboxItem(
                    platform(),
                    PlatformModels.InboxItemType.PULL_REQUEST,
                    num,
                    text(pr, "title"),
                    text(pr, "state"),
                    author,
                    text(head, "ref"),
                    text(base, "ref"),
                    buildPrFetchRef(num),
                    text(pr, "html_url", "web_url"),
                    text(pr, "updated_at", "created_at")
            ));
        }
        return items;
    }

    protected List<PlatformModels.PlatformInboxItem> parseStandardIssues(JsonNode root, boolean filterOutPullRequests) {
        List<PlatformModels.PlatformInboxItem> items = new ArrayList<>();
        for (JsonNode issue : arrayElements(root)) {
            if (filterOutPullRequests && issue.has("pull_request") && !issue.get("pull_request").isNull()) {
                continue;
            }
            long num = number(issue, "number", "iid");
            items.add(new PlatformModels.PlatformInboxItem(
                    platform(),
                    PlatformModels.InboxItemType.ISSUE,
                    num,
                    text(issue, "title"),
                    text(issue, "state"),
                    extractUserLogin(issue.get("user")),
                    "",
                    "",
                    "",
                    text(issue, "html_url", "web_url"),
                    text(issue, "updated_at", "created_at")
            ));
        }
        return items;
    }

    protected List<PlatformModels.PlatformComment> parseStandardComments(JsonNode root) {
        List<PlatformModels.PlatformComment> comments = new ArrayList<>();
        for (JsonNode c : arrayElements(root)) {
            comments.add(parseStandardComment(c));
        }
        return comments;
    }

    protected PlatformModels.PlatformComment parseStandardComment(JsonNode c) {
        return new PlatformModels.PlatformComment(
                text(c, "id"),
                extractUserLogin(c.get("user")),
                text(c, "body"),
                text(c, "created_at", "updated_at"),
                text(c, "html_url", "web_url")
        );
    }

    protected static String extractUserLogin(JsonNode userNode) {
        return text(userNode, "login", "username", "name");
    }

    protected static Map<String, Object> buildStandardReleasePayload(
            PlatformModels.ReleaseRequest request, String defaultTargetCommitish) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tag_name", request.tagName());
        String commitish = (request.targetCommitish() != null && !request.targetCommitish().isBlank())
                ? request.targetCommitish().trim()
                : defaultTargetCommitish;
        if (commitish != null && !commitish.isBlank()) {
            payload.put("target_commitish", commitish);
        }
        String title = (request.title() != null && !request.title().isBlank())
                ? request.title().trim()
                : request.tagName();
        payload.put("name", title);
        payload.put("body", request.body() == null ? "" : request.body());
        payload.put("prerelease", request.prerelease());
        return payload;
    }

    protected static PlatformModels.CreatedRelease parseCreatedRelease(
            JsonNode node,
            String fallbackTag,
            String fallbackTitle,
            String fallbackHtmlUrl,
            boolean reusedExisting) {
        String id = text(node, "id");
        String tag = text(node, "tag_name");
        if (tag.isBlank()) {
            tag = fallbackTag;
        }
        String title = text(node, "name");
        if (title.isBlank()) {
            title = fallbackTitle;
        }
        String htmlUrl = text(node, "html_url", "web_url");
        if (htmlUrl.isBlank()) {
            htmlUrl = fallbackHtmlUrl;
        }
        String uploadUrl = text(node, "upload_url");
        return new PlatformModels.CreatedRelease(id, tag, title, htmlUrl, uploadUrl, reusedExisting);
    }

    protected static long safeFileSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0L;
        }
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        String singleLine = body.replaceAll("\\s+", " ").trim();
        return singleLine.length() > 200 ? singleLine.substring(0, 200) + "..." : singleLine;
    }

    public static final class PlatformHttpException extends IOException {
        private final int statusCode;

        public PlatformHttpException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }
}
