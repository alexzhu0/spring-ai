/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.mcp.server.common.autoconfigure;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.ai.mcp.AsyncMcpToolCallback;
import org.springframework.ai.mcp.AsyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpConnection;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpToolCallback;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpToolCallbackProvider;
import org.springframework.ai.mcp.modern.client.McpModernConnectionInfo;
import org.springframework.ai.mcp.modern.client.SyncModernMcpConnection;
import org.springframework.ai.mcp.modern.client.SyncModernMcpToolCallback;
import org.springframework.ai.mcp.modern.client.SyncModernMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ToolCallbackUtils}.
 */
@ExtendWith(OutputCaptureExtension.class)
class ToolCallbackUtilsTests {

	@Test
	void includeMcpToolsFalseExcludesLegacyAndModernMcpToolsAndLogsDefaultWarning(CapturedOutput output) {
		ToolCallbackProvider embeddedSyncModern = mock(ToolCallbackProvider.class);
		ToolCallbackProvider embeddedAsyncModern = mock(ToolCallbackProvider.class);
		AtomicInteger standaloneClientsCreated = new AtomicInteger();

		McpSyncClient legacySyncClient = mockLegacySyncClient("legacy_sync_provider_tool");
		McpAsyncClient legacyAsyncClient = mockLegacyAsyncClient("legacy_async_provider_tool");

		List<ToolCallback> directCallbacks = List.of(regularCallback("regular-tool"),
				legacySyncCallback("legacy-sync-direct"), legacyAsyncCallback("legacy-async-direct"),
				modernSyncCallback("modern-sync-direct"), modernAsyncCallback("modern-async-direct"));

		List<ToolCallbackProvider> providers = List.of(
				SyncMcpToolCallbackProvider.builder()
					.mcpClients(legacySyncClient)
					.modernToolCallbackProvider(embeddedSyncModern)
					.build(),
				AsyncMcpToolCallbackProvider.builder()
					.mcpClients(legacyAsyncClient)
					.modernToolCallbackProvider(embeddedAsyncModern)
					.build(),
				standaloneSyncModernProvider(standaloneClientsCreated),
				standaloneAsyncModernProvider(standaloneClientsCreated));

		List<ToolCallback> result = aggregate(directCallbacks, providers, false);

		assertThat(result).extracting(cb -> cb.getToolDefinition().name()).containsExactly("regular-tool");
		assertThat(standaloneClientsCreated).hasValue(0);
		verifyNoInteractions(embeddedSyncModern, embeddedAsyncModern);
		assertThat(output).contains("Found MCP Clients.")
			.contains("spring.ai.mcp.server.expose-mcp-client-tools=true")
			.doesNotContain("Found modern MCP client tools.");
	}

	@Test
	void includeMcpToolsTrueExposesLegacyAndSkipsModernWithoutQueryingModernProviders(CapturedOutput output) {
		ToolCallbackProvider embeddedSyncModern = mock(ToolCallbackProvider.class);
		ToolCallbackProvider embeddedAsyncModern = mock(ToolCallbackProvider.class);
		AtomicInteger standaloneClientsCreated = new AtomicInteger();

		McpSyncClient legacySyncClient = mockLegacySyncClient("legacy_sync_provider_tool");
		McpAsyncClient legacyAsyncClient = mockLegacyAsyncClient("legacy_async_provider_tool");

		List<ToolCallback> directCallbacks = List.of(regularCallback("regular-tool"),
				legacySyncCallback("legacy-sync-direct"), legacyAsyncCallback("legacy-async-direct"),
				modernSyncCallback("modern-sync-direct"), modernAsyncCallback("modern-async-direct"));

		List<ToolCallbackProvider> providers = List.of(
				SyncMcpToolCallbackProvider.builder()
					.mcpClients(legacySyncClient)
					.modernToolCallbackProvider(embeddedSyncModern)
					.build(),
				AsyncMcpToolCallbackProvider.builder()
					.mcpClients(legacyAsyncClient)
					.modernToolCallbackProvider(embeddedAsyncModern)
					.build(),
				standaloneSyncModernProvider(standaloneClientsCreated),
				standaloneAsyncModernProvider(standaloneClientsCreated));

		List<ToolCallback> result = aggregate(directCallbacks, providers, true);

		assertThat(result).extracting(cb -> cb.getToolDefinition().name())
			.containsExactlyInAnyOrder("regular-tool", "legacy-sync-direct", "legacy-async-direct",
					"legacy_sync_provider_tool", "legacy_async_provider_tool");
		assertThat(standaloneClientsCreated).hasValue(0);
		verifyNoInteractions(embeddedSyncModern, embeddedAsyncModern);
		assertThat(output).contains("Found modern MCP client tools.")
			.contains("spring.ai.mcp.server.expose-mcp-client-tools=true")
			.contains("@McpTool")
			.doesNotContain("Found MCP Clients.");
	}

	@Test
	void includeMcpToolsTrueDefensivelyFiltersModernCallbacksFromCustomProvider(CapturedOutput output) {
		ToolCallbackProvider customProvider = () -> new ToolCallback[] { regularCallback("custom-regular"),
				modernSyncCallback("custom-modern-sync"), modernAsyncCallback("custom-modern-async") };

		List<ToolCallback> result = aggregate(List.of(), List.of(customProvider), true);

		assertThat(result).extracting(cb -> cb.getToolDefinition().name()).containsExactly("custom-regular");
		assertThat(output).contains("Found modern MCP client tools.");
	}

	@Test
	void includeMcpToolsTrueDoesNotWarnWhenOnlyLegacyMcpToolsArePresent(CapturedOutput output) {
		McpSyncClient legacySyncClient = mockLegacySyncClient("legacy_only_tool");
		SyncMcpToolCallbackProvider provider = SyncMcpToolCallbackProvider.builder()
			.mcpClients(legacySyncClient)
			.build();

		List<ToolCallback> result = aggregate(List.of(), List.of(provider), true);

		assertThat(result).extracting(cb -> cb.getToolDefinition().name()).containsExactly("legacy_only_tool");
		assertThat(output).doesNotContain("Found modern MCP client tools.").doesNotContain("Found MCP Clients.");
	}

	private static List<ToolCallback> aggregate(List<ToolCallback> directCallbacks,
			List<ToolCallbackProvider> providers, boolean includeMcpTools) {
		ObjectProvider<List<ToolCallback>> directListProvider = new SimpleObjectProvider<>(List.of(directCallbacks));
		ObjectProvider<List<ToolCallbackProvider>> tcbProviderList = new SimpleObjectProvider<>(List.of(providers));
		ObjectProvider<ToolCallbackProvider> tcbProviders = new SimpleObjectProvider<>(List.of());
		return ToolCallbackUtils.aggregateToolCallbacks(directListProvider, List.of(), tcbProviderList, tcbProviders,
				includeMcpTools);
	}

	private static ToolCallback regularCallback(String name) {
		return FunctionToolCallback.builder(name, Function.identity())
			.description(name)
			.inputType(String.class)
			.build();
	}

	private static ToolCallback legacySyncCallback(String name) {
		McpSyncClient client = mock(McpSyncClient.class);
		McpSchema.Tool tool = mock(McpSchema.Tool.class);
		when(tool.name()).thenReturn(name);
		when(tool.description()).thenReturn(name);
		when(client.getClientInfo()).thenReturn(McpSchema.Implementation.builder("legacy-sync", "1.0.0").build());
		return SyncMcpToolCallback.builder().mcpClient(client).tool(tool).prefixedToolName(name).build();
	}

	private static ToolCallback legacyAsyncCallback(String name) {
		McpAsyncClient client = mock(McpAsyncClient.class);
		McpSchema.Tool tool = mock(McpSchema.Tool.class);
		when(tool.name()).thenReturn(name);
		when(tool.description()).thenReturn(name);
		when(client.getClientInfo()).thenReturn(McpSchema.Implementation.builder("legacy-async", "1.0.0").build());
		return AsyncMcpToolCallback.builder().mcpClient(client).tool(tool).prefixedToolName(name).build();
	}

	private static ToolCallback modernSyncCallback(String name) {
		io.modelcontextprotocol.modern.client.McpSyncClient client = io.modelcontextprotocol.modern.client.McpClient
			.sync(request -> Flux.empty())
			.build();
		io.modelcontextprotocol.modern.McpSchema.Tool tool = io.modelcontextprotocol.modern.McpSchema.Tool
			.builder(name, Map.of("type", "object"))
			.build();
		return SyncModernMcpToolCallback.builder().mcpClient(client).tool(tool).prefixedToolName(name).build();
	}

	private static ToolCallback modernAsyncCallback(String name) {
		io.modelcontextprotocol.modern.client.McpAsyncClient client = io.modelcontextprotocol.modern.client.McpClient
			.async(request -> Flux.empty())
			.build();
		io.modelcontextprotocol.modern.McpSchema.Tool tool = io.modelcontextprotocol.modern.McpSchema.Tool
			.builder(name, Map.of("type", "object"))
			.build();
		return AsyncModernMcpToolCallback.builder().mcpClient(client).tool(tool).prefixedToolName(name).build();
	}

	private static McpSyncClient mockLegacySyncClient(String toolName) {
		McpSyncClient client = mock(McpSyncClient.class);
		McpSchema.Tool tool = mock(McpSchema.Tool.class);
		when(tool.name()).thenReturn(toolName);
		when(tool.description()).thenReturn(toolName);
		when(client.getClientInfo()).thenReturn(McpSchema.Implementation.builder("legacy-sync", "1.0.0").build());
		when(client.getClientCapabilities()).thenReturn(McpSchema.ClientCapabilities.builder().build());
		when(client.listTools()).thenReturn(McpSchema.ListToolsResult.builder(List.of(tool)).build());
		return client;
	}

	private static McpAsyncClient mockLegacyAsyncClient(String toolName) {
		McpAsyncClient client = mock(McpAsyncClient.class);
		McpSchema.Tool tool = mock(McpSchema.Tool.class);
		when(tool.name()).thenReturn(toolName);
		when(tool.description()).thenReturn(toolName);
		when(client.getClientInfo()).thenReturn(McpSchema.Implementation.builder("legacy-async", "1.0.0").build());
		when(client.getClientCapabilities()).thenReturn(McpSchema.ClientCapabilities.builder().build());
		when(client.listTools()).thenReturn(Mono.just(McpSchema.ListToolsResult.builder(List.of(tool)).build()));
		return client;
	}

	private static SyncModernMcpToolCallbackProvider standaloneSyncModernProvider(AtomicInteger clientsCreated) {
		McpModernConnectionInfo info = new McpModernConnectionInfo("tickets",
				io.modelcontextprotocol.modern.McpSchema.Implementation.builder("test-client", "1").build());
		return SyncModernMcpToolCallbackProvider.builder().connection(SyncModernMcpConnection.perRequest(info, () -> {
			clientsCreated.incrementAndGet();
			return io.modelcontextprotocol.modern.client.McpClient.sync(request -> Flux.empty()).build();
		})).build();
	}

	private static AsyncModernMcpToolCallbackProvider standaloneAsyncModernProvider(AtomicInteger clientsCreated) {
		McpModernConnectionInfo info = new McpModernConnectionInfo("billing",
				io.modelcontextprotocol.modern.McpSchema.Implementation.builder("test-client", "1").build());
		return AsyncModernMcpToolCallbackProvider.builder().connection(AsyncModernMcpConnection.perRequest(info, () -> {
			clientsCreated.incrementAndGet();
			return io.modelcontextprotocol.modern.client.McpClient.async(request -> Flux.empty()).build();
		})).build();
	}

	private static final class SimpleObjectProvider<T> implements ObjectProvider<T> {

		private final List<T> items;

		private SimpleObjectProvider(List<T> items) {
			this.items = items;
		}

		@Override
		public T getObject(Object... args) throws BeansException {
			throw new UnsupportedOperationException();
		}

		@Override
		public T getIfAvailable() throws BeansException {
			throw new UnsupportedOperationException();
		}

		@Override
		public T getIfUnique() throws BeansException {
			throw new UnsupportedOperationException();
		}

		@Override
		public T getObject() throws BeansException {
			throw new UnsupportedOperationException();
		}

		@Override
		public Stream<T> stream() {
			return this.items.stream();
		}

	}

}
