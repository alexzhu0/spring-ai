/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.mcp.server.common.autoconfigure;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.ai.mcp.AsyncMcpToolCallback;
import org.springframework.ai.mcp.AsyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpToolCallback;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpToolCallbackProvider;
import org.springframework.ai.mcp.modern.client.SyncModernMcpToolCallback;
import org.springframework.ai.mcp.modern.client.SyncModernMcpToolCallbackProvider;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerProperties;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;

/**
 * @author Daniel Garnier-Moiroux
 */
final class ToolCallbackUtils {

	private static final Log log = LogFactory.getLog(ToolCallbackUtils.class);

	private ToolCallbackUtils() {
	}

	static List<ToolCallback> aggregateToolCallbacks(ObjectProvider<List<ToolCallback>> toolCalls,
			List<ToolCallback> toolCallbackList, ObjectProvider<List<ToolCallbackProvider>> tcbProviderList,
			ObjectProvider<ToolCallbackProvider> tcbProviders, boolean includeMcpTools) {
		AtomicBoolean hasExcludedToolProvider = new AtomicBoolean(false);
		AtomicBoolean hasExcludedModernMcpTools = new AtomicBoolean(false);

		var allToolCallbacks = Stream.concat(toolCalls.stream().flatMap(List::stream), toolCallbackList.stream())
			.filter(Objects::nonNull)
			.filter(toolCallback -> {
				if (isModernMcpToolCallback(toolCallback)) {
					if (includeMcpTools) {
						hasExcludedModernMcpTools.set(true);
					}
					return false;
				}
				return includeMcpTools || !isMcpToolCallback(toolCallback);
			});

		var allCallbackProviders = Stream.concat(tcbProviderList.stream().flatMap(List::stream), tcbProviders.stream());
		var filteredProviders = allCallbackProviders.filter(provider -> {
			if (!includeMcpTools && isMcpToolProvider(provider)) {
				hasExcludedToolProvider.set(true);
				return false;
			}
			if (includeMcpTools && isModernMcpToolProvider(provider)) {
				hasExcludedModernMcpTools.set(true);
				return false;
			}
			return true;
		}).distinct();
		var toolCallbacksFromProviders = filteredProviders
			.flatMap(provider -> resolveToolCallbacks(provider, hasExcludedModernMcpTools))
			.filter(Objects::nonNull)
			.filter(toolCallback -> {
				if (isModernMcpToolCallback(toolCallback)) {
					if (includeMcpTools) {
						hasExcludedModernMcpTools.set(true);
					}
					return false;
				}
				return true;
			});

		var toolCallbacks = Stream.concat(allToolCallbacks, toolCallbacksFromProviders).toList();

		// After consuming all the streams, log if we have excluded MCP tools
		if (log.isWarnEnabled() && hasExcludedToolProvider.get()) {
			log.warn(
					"Found MCP Clients. The MCP Client tools will not be exposed by the MCP Server. If you would like to expose the tools, set "
							+ McpServerProperties.CONFIG_PREFIX + ".expose-mcp-client-tools=true.");
		}
		if (log.isWarnEnabled() && hasExcludedModernMcpTools.get()) {
			log.warn("Found modern MCP client tools. Modern MCP client tools are resolved per request and cannot be "
					+ "re-exposed via " + McpServerProperties.CONFIG_PREFIX
					+ ".expose-mcp-client-tools=true. Resolve them per request inside @McpTool methods instead.");
		}
		return toolCallbacks;
	}

	private static Stream<ToolCallback> resolveToolCallbacks(ToolCallbackProvider provider,
			AtomicBoolean hasExcludedModernMcpTools) {
		ToolCallback[] callbacks;
		if (provider instanceof SyncMcpToolCallbackProvider syncProvider) {
			if (syncProvider.hasModernToolCallbackProvider()) {
				hasExcludedModernMcpTools.set(true);
			}
			callbacks = syncProvider.getToolCallbacks(false);
		}
		else if (provider instanceof AsyncMcpToolCallbackProvider asyncProvider) {
			if (asyncProvider.hasModernToolCallbackProvider()) {
				hasExcludedModernMcpTools.set(true);
			}
			callbacks = asyncProvider.getToolCallbacks(false);
		}
		else {
			callbacks = provider.getToolCallbacks();
		}
		return callbacks != null ? Arrays.stream(callbacks) : Stream.empty();
	}

	static boolean isModernMcpToolCallback(ToolCallback toolCallback) {
		return (toolCallback instanceof SyncModernMcpToolCallback)
				|| (toolCallback instanceof AsyncModernMcpToolCallback);
	}

	static boolean isMcpToolCallback(ToolCallback toolCallback) {
		return (toolCallback instanceof SyncMcpToolCallback) || (toolCallback instanceof AsyncMcpToolCallback)
				|| isModernMcpToolCallback(toolCallback);
	}

	static boolean isModernMcpToolProvider(ToolCallbackProvider tcbp) {
		return (tcbp instanceof SyncModernMcpToolCallbackProvider)
				|| (tcbp instanceof AsyncModernMcpToolCallbackProvider);
	}

	static boolean isMcpToolProvider(ToolCallbackProvider tcbp) {
		return (tcbp instanceof SyncMcpToolCallbackProvider) || (tcbp instanceof AsyncMcpToolCallbackProvider)
				|| isModernMcpToolProvider(tcbp);
	}

}
