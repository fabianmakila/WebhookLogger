package fi.fabianadrian.webhooklogger.common.webhook;

import dev.vankka.mcdiscordreserializer.discord.DiscordSerializer;
import dev.vankka.mcdiscordreserializer.discord.DiscordSerializerOptions;
import fi.fabianadrian.webhooklogger.common.WebhookLogger;
import fi.fabianadrian.webhooklogger.common.config.MainConfig;
import io.github._4drian3d.jdwebhooks.WebHook;
import io.github._4drian3d.jdwebhooks.WebHookClient;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.ComponentEncoder;
import net.kyori.adventure.text.serializer.ansi.ANSIComponentSerializer;
import net.kyori.ansi.ColorLevel;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WebhookClient {
	private final WebHookClient client;
	private final WebhookLogger webhookLogger;
	private final ScheduledFuture<?> scheduledSendMessageTask;
	private final MainConfig.WebhookConfig config;
	private final ComponentEncoder<Component, String> serializer;
	private final Queue<String> queue = new ArrayDeque<>();
	private final Supplier<StringJoiner> joinerFactory;
	private CompletableFuture<?> pending = CompletableFuture.completedFuture(null);

	public WebhookClient(WebhookLogger webhookLogger, MainConfig.WebhookConfig config, ScheduledExecutorService scheduler) {
		this.webhookLogger = webhookLogger;
		this.config = config;
		this.client = WebHookClient.fromURL(config.url());

		switch (config.messageStyle()) {
			case NORMAL -> {
				DiscordSerializer discordSerializer = new DiscordSerializer();
				discordSerializer.setDefaultOptions(DiscordSerializerOptions.defaults().withFlattener(webhookLogger.componentFlattener()));
				this.serializer = discordSerializer;
				this.joinerFactory = () -> new StringJoiner("\n");
			}
			case CODE_BLOCK -> {
				this.joinerFactory = () -> new StringJoiner("\n", "```ansi\n", "\n```");
				this.serializer = ANSIComponentSerializer
						.builder()
						.colorLevel(ColorLevel.INDEXED_8)
						.flattener(webhookLogger.componentFlattener())
						.build();
			}
			default -> throw new IllegalStateException("Unknown message style");
		}

		this.scheduledSendMessageTask = scheduler.scheduleAtFixedRate(
				this::send,
				0,
				config.sendRate(),
				TimeUnit.SECONDS
		);
	}

	public List<Key> subscribed() {
		return this.config.events();
	}

	// Queues the message to be sent
	public void queue(Component component) {
		String serialized = this.serializer.serialize(component);

		for (Map.Entry<Pattern, String> entry : this.webhookLogger.mainConfig().textReplacements().entrySet()) {
			Matcher matcher = entry.getKey().matcher(serialized);
			serialized = matcher.replaceAll(entry.getValue());
		}

		this.queue.add(serialized);
	}

	public void shutdown() {
		if (this.scheduledSendMessageTask != null) {
			this.scheduledSendMessageTask.cancel(false);
		}
	}

	private void send() {
		if (!this.pending.isDone() || this.queue.isEmpty() || this.queue.size() < this.config.minimumBatchSize()) {
			return;
		}

		StringJoiner joiner = this.joinerFactory.get();
		int joined = 0;
		for (String message : this.queue) {
			if (joiner.length() + message.length() <= 2000) {
				break;
			}
			joiner.add(message);
			joined++;
		}

		final int joinedTotal = joined;

		WebHook webHook = WebHook.builder().content(joiner.toString()).build();
		this.pending = this.client.sendWebHook(webHook).thenAccept((response) -> {
			switch (response.statusCode()) {
				case 204 -> {
					for (int i = 0; i < joinedTotal; i++) {
						this.queue.remove();
					}
				}
				case 429 ->
						this.webhookLogger.logger().warn("Failed to send a webhook to {} due to rate limit. Consider increasing the sendRate in the configuration to avoid this", this.config.url());
				default ->
						this.webhookLogger.logger().warn("Failed to send a webhook to {}. Got status code {}", this.config.url(), response.statusCode());
			}
		});
	}
}
