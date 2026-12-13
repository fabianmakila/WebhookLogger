package fi.fabianadrian.webhooklogger.common.webhook;

import fi.fabianadrian.webhooklogger.api.WebhookManager;
import fi.fabianadrian.webhooklogger.common.WebhookLogger;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

public final class WebhookManagerImpl implements WebhookManager {
	private final WebhookLogger webhookLogger;
	private final List<WebhookClient> clients = new ArrayList<>();
	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

	public WebhookManagerImpl(WebhookLogger webhookLogger) {
		this.webhookLogger = webhookLogger;
	}

	public void reload() {
		this.clients.forEach(WebhookClient::shutdown);
		this.clients.clear();
		parseWebhooks();
	}

	public void shutdown() {
		this.clients.forEach(WebhookClient::shutdown);
		this.scheduler.shutdown();
	}

	private void parseWebhooks() {
		this.webhookLogger.mainConfig().webhooks().forEach(webhook -> {
			if (webhook.url().isBlank()) {
				this.webhookLogger.logger().warn("You have a webhook with empty URL.");
				return;
			}

			if (webhook.events().isEmpty()) {
				this.webhookLogger.logger().warn("You have a webhook with empty events.");
				return;
			}

			WebhookClient client = new WebhookClient(this.webhookLogger, webhook, this.scheduler);
			this.clients.add(client);
		});
	}

	@Override
	public void queue(Key key, Component component) {
		this.clients.forEach(client -> {
			if (client.subscribed().contains(key)) {
				client.queue(component);
			}
		});
	}
}
