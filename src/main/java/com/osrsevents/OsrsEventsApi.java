package com.osrsevents;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** The osrs-events plugin API. Every call is enqueued; callbacks run on the OkHttp pool. */
@Slf4j
@Singleton
class OsrsEventsApi
{
	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	/**
	 * Sent with every request so the server can tell which build a report came
	 * from. Kept in step with runelite-plugin.properties by a test: the Plugin
	 * Hub builds with its own build file, so nothing can fill it in at build time.
	 */
	static final String VERSION = "0.0.6";

	/** status is -1 when the request never got an answer. */
	interface Result
	{
		void done(int status, String body);
	}

	/**
	 * Failures the site cannot have counted itself, keyed "endpoint:status":
	 * no answer at all (-1), or a 502/503/504 from in front of it. Sent along
	 * with the next request so they show up in the site's admin.
	 */
	private final Map<String, Integer> unseenFailures = new ConcurrentHashMap<>();

	@Inject
	private OkHttpClient http;

	@Inject
	private Gson gson;

	@Inject
	private OsrsEventsConfig config;

	/**
	 * The plugin code goes in a header, so it only ever travels over https.
	 * The one exception is http to 127.0.0.1: that never leaves the machine,
	 * and it is how a local development server is reached. Anything else is
	 * not a server.
	 */
	static HttpUrl baseUrl(String serverUrl)
	{
		HttpUrl url = HttpUrl.parse(serverUrl.trim());

		return url != null && (url.isHttps() || "127.0.0.1".equals(url.host())) ? url : null;
	}

	/** The address as it is saved with an unsent report. */
	static String serverKey(String serverUrl)
	{
		HttpUrl url = baseUrl(serverUrl);
		return url == null ? serverUrl.trim() : url.toString();
	}

	boolean isConfigured()
	{
		return !config.token().trim().isEmpty() && baseUrl(config.serverUrl()) != null;
	}

	void fetchEvents(Result result)
	{
		Request request = request("events");
		if (request == null)
		{
			return;
		}
		send(request.newBuilder().get().build(), "events", result);
	}

	void postCompletion(ApiModels.Completion completion, Result result)
	{
		Request request = request("completions");
		if (request == null)
		{
			result.done(-1, null);
			return;
		}
		send(request.newBuilder().post(RequestBody.create(JSON, gson.toJson(completion))).build(), "completions", result);
	}

	void postIdentity(ApiModels.Identity identity, Result result)
	{
		Request request = request("identity");
		if (request == null)
		{
			result.done(-1, null);
			return;
		}
		send(request.newBuilder().post(RequestBody.create(JSON, gson.toJson(identity))).build(), "identity", result);
	}

	<T> T parse(String body, Class<T> type)
	{
		try
		{
			return gson.fromJson(body, type);
		}
		catch (JsonParseException e)
		{
			log.debug("Unreadable response from osrs-events", e);
			return null;
		}
	}

	void message(String body, Consumer<String> onMessage)
	{
		ApiModels.ErrorResponse error = parse(body, ApiModels.ErrorResponse.class);
		if (error != null && error.message != null)
		{
			onMessage.accept(error.message);
		}
	}

	private Request request(String path)
	{
		String token = config.token().trim();
		HttpUrl base = baseUrl(config.serverUrl());
		if (token.isEmpty() || base == null)
		{
			return null;
		}

		HttpUrl url = base.newBuilder()
			.addPathSegments("api/plugin/v1")
			.addPathSegment(path)
			.build();

		return new Request.Builder()
			.url(url)
			.header("Authorization", "Bearer " + token)
			.header("Accept", "application/json")
			.header("X-Plugin-Version", VERSION)
			.build();
	}

	private void send(Request request, String endpoint, Result result)
	{
		Map<String, Integer> carried = drainFailures();
		Request withFailures = carried.isEmpty() ? request
			: request.newBuilder().header("X-Plugin-Failures", failuresHeader(carried)).build();

		http.newCall(withFailures).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("osrs-events request failed", e);
				unseen(carried, endpoint, -1);
				result.done(-1, null);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				if (unseenBySite(response.code()))
				{
					unseen(carried, endpoint, response.code());
				}

				try (ResponseBody body = response.body())
				{
					result.done(response.code(), body == null ? null : body.string());
				}
				catch (IOException e)
				{
					log.debug("osrs-events response unreadable", e);
					result.done(-1, null);
				}
			}
		});
	}

	static boolean unseenBySite(int status)
	{
		return status == -1 || status == 502 || status == 503 || status == 504;
	}

	/** "completions:504:2,events:-1:1", in a stable order. */
	static String failuresHeader(Map<String, Integer> failures)
	{
		StringBuilder header = new StringBuilder();
		new TreeMap<>(failures).forEach((key, count) ->
		{
			if (header.length() > 0)
			{
				header.append(',');
			}
			header.append(key).append(':').append(count);
		});
		return header.toString();
	}

	/** The carried failures did not arrive either, so they go back, plus this one. */
	private void unseen(Map<String, Integer> carried, String endpoint, int status)
	{
		carried.forEach(this::countFailure);
		countFailure(endpoint + ":" + status, 1);
	}

	private void countFailure(String key, int count)
	{
		unseenFailures.merge(key, count, (a, b) -> Math.min(a + b, 1000));
	}

	private Map<String, Integer> drainFailures()
	{
		Map<String, Integer> drained = new TreeMap<>();
		for (String key : unseenFailures.keySet())
		{
			Integer count = unseenFailures.remove(key);
			if (count != null)
			{
				drained.put(key, count);
			}
		}
		return drained;
	}
}
