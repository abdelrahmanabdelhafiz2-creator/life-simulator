package com.novaris.lifesimulator.testsupport;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/**
 * A scripted language-model server on 127.0.0.1 for tests. It speaks the wire formats of the real adapters
 * (OpenAI chat completions as LM Studio serves them, and Gemini generateContent), so tests that use it exercise the
 * real HTTP client code. It is a <b>test double</b>: results from tests that use it are mocked-provider results, never
 * real provider results.
 */
public final class FakeLlmServer implements AutoCloseable {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	public record Recorded(String method, String path, Map<String, String> headers, String body) {
		public String header(String name) {
			return headers.get(name.toLowerCase());
		}
	}

	/**
	 * {@code delayMillis}: wait before anything is sent (the headers come late). {@code stallMillis}: send the headers and one
	 * blank byte at once, then wait before the rest of the body, which is what OpenRouter does while a model is still thinking
	 * (it answers 200 early and pads the body with whitespace). A client that only limits the wait for the headers hangs here.
	 */
	public record Reply(int status, String body, long delayMillis, Map<String, String> headers, long stallMillis) {
		public Reply(int status, String body, long delayMillis, Map<String, String> headers) { this(status, body, delayMillis, headers, 0); }
		public static Reply json(int status, String body) { return new Reply(status, body, 0, Map.of()); }
		public static Reply delayed(Reply base, long delayMillis) { return new Reply(base.status, base.body, delayMillis, base.headers); }
		public static Reply stalled(Reply base, long stallMillis) { return new Reply(base.status, base.body, 0, base.headers, stallMillis); }

		/** An OpenAI-style chat completion whose assistant message is {@code content}. */
		public static Reply chat(String content) {
			String escaped = JSON.writeValueAsString(content);
			return json(200, "{\"id\":\"fake-1\",\"model\":\"fake-model\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
					+ escaped + "},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":7}}");
		}

		/** A Gemini generateContent answer. */
		public static Reply gemini(String text) {
			String escaped = JSON.writeValueAsString(text);
			return json(200, "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":" + escaped
					+ "}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":5,\"candidatesTokenCount\":3}}");
		}

		public static Reply error(int status, String message) {
			return json(status, "{\"error\":{\"code\":" + status + ",\"message\":" + JSON.writeValueAsString(message) + "}}");
		}
	}

	private final HttpServer server;
	private final List<Recorded> requests = new CopyOnWriteArrayList<>();
	private volatile Function<Recorded, Reply> handler = FakeLlmServer::defaultReply;

	private FakeLlmServer(HttpServer server) {
		this.server = server;
	}

	public static FakeLlmServer start() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
			FakeLlmServer fake = new FakeLlmServer(server);
			server.createContext("/", fake::handle);
			server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
				Thread t = new Thread(r, "fake-llm");
				t.setDaemon(true);
				return t;
			}));
			server.start();
			return fake;
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Base URL for OpenAI-compatible clients (LM Studio style). */
	public String openAiBaseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"; }

	/** Base URL for the Gemini adapter. */
	public String geminiBaseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta"; }

	public int port() { return server.getAddress().getPort(); }

	public void handler(Function<Recorded, Reply> handler) { this.handler = handler; }

	public void reset() {
		requests.clear();
		handler = FakeLlmServer::defaultReply;
	}

	public List<Recorded> requests() { return new ArrayList<>(requests); }

	public List<Recorded> chatRequests() {
		return requests.stream().filter(r -> r.path().endsWith("/chat/completions") || r.path().endsWith(":generateContent")).toList();
	}

	@Override
	public void close() {
		server.stop(0);
	}

	private static Reply defaultReply(Recorded r) {
		if (r.path().endsWith("/models") && "GET".equals(r.method())) {
			return r.path().contains("v1beta")
					? Reply.json(200, "{\"models\":[{\"name\":\"models/fake-gemini\",\"displayName\":\"Fake Gemini\",\"supportedGenerationMethods\":[\"generateContent\"]},{\"name\":\"models/embed\",\"supportedGenerationMethods\":[\"embedContent\"]}]}")
					: Reply.json(200, "{\"data\":[{\"id\":\"fake-model\"},{\"id\":\"text-embedding-fake\"}]}");
		}
		return r.path().contains("generateContent") ? Reply.gemini("OK") : Reply.chat("OK");
	}

	private void handle(HttpExchange exchange) throws IOException {
		Map<String, String> headers = new HashMap<>();
		exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), String.join(",", v)));
		String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		Recorded recorded = new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, body);
		requests.add(recorded);
		Reply reply;
		try {
			reply = handler.apply(recorded);
		}
		catch (RuntimeException e) {
			reply = Reply.error(500, "fake server handler failed: " + e.getMessage());
		}
		if (reply.delayMillis() > 0) {
			try {
				Thread.sleep(reply.delayMillis());
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
		reply.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		if (reply.stallMillis() > 0) {
			try (OutputStream out = exchange.getResponseBody()) {
				exchange.sendResponseHeaders(reply.status(), 0); // chunked: the length is not known yet
				out.write(' ');
				out.flush();
				Thread.sleep(reply.stallMillis());
				out.write(bytes);
			}
			catch (IOException ignored) {
				// the client gave up (timeout test)
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			finally {
				exchange.close();
			}
			return;
		}
		try {
			exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
			if (bytes.length > 0) {
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(bytes);
				}
			}
		}
		catch (IOException ignored) {
			// the client gave up (timeout test)
		}
		finally {
			exchange.close();
		}
	}
}
