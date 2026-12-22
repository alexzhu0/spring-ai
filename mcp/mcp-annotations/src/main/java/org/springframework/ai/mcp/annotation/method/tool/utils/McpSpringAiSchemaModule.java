/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.mcp.annotation.method.tool.utils;

import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.victools.jsonschema.generator.FieldScope;
import com.github.victools.jsonschema.generator.MemberScope;
import com.github.victools.jsonschema.generator.MethodScope;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.util.json.schema.AbstractSpringAiSchemaModule;
import org.springframework.core.Nullness;
import org.springframework.util.StringUtils;

/**
 * JSON Schema Generator Module for Spring AI MCP.
 * <p>
 * This module provides a set of customizations to the JSON Schema generator to support
 * the Spring AI MCP framework. It allows extracting descriptions from
 * {@code @McpToolParam(description = ...)} and {@code @ToolParam(description = ...)}
 * annotations, determining whether a property is required based on the presence of a
 * series of annotations, and optionally marking nullable or optional properties as
 * allowing {@code null} values in generated schemas.
 *
 * @author Thomas Vitale
 * @author Christian Tzolov
 * @since 1.0.0
 */
public final class McpSpringAiSchemaModule extends AbstractSpringAiSchemaModule {

	private final boolean allowNullForOptionalProperties;

	public McpSpringAiSchemaModule(Option... options) {
		this(false, options);
	}

	/**
	 * Create a new {@link McpSpringAiSchemaModule}.
	 * @param allowNullForOptionalProperties whether optional or nullable properties
	 * should allow {@code null} values in the generated JSON Schema
	 * @param options base schema module options
	 * @since 2.1.2
	 */
	public McpSpringAiSchemaModule(boolean allowNullForOptionalProperties, Option... options) {
		super(options);
		this.allowNullForOptionalProperties = allowNullForOptionalProperties;
	}

	@Override
	public void applyToConfigBuilder(SchemaGeneratorConfigBuilder builder) {
		super.applyToConfigBuilder(builder);
		if (this.allowNullForOptionalProperties) {
			builder.forFields().withNullableCheck(this::checkNullable);
			builder.forMethods().withNullableCheck(this::checkNullable);
		}
	}

	@Override
	protected @Nullable String resolveToolParamDescription(MemberScope<?, ?> member) {
		var mcpToolParamAnnotation = member.getAnnotationConsideringFieldAndGetter(McpToolParam.class);
		if (mcpToolParamAnnotation != null && StringUtils.hasText(mcpToolParamAnnotation.description())) {
			return mcpToolParamAnnotation.description();
		}
		var toolParamAnnotation = member.getAnnotationConsideringFieldAndGetter(ToolParam.class);
		if (toolParamAnnotation != null && StringUtils.hasText(toolParamAnnotation.description())) {
			return toolParamAnnotation.description();
		}
		return null;
	}

	@Override
	protected @Nullable Boolean resolveToolParamRequired(MemberScope<?, ?> member) {
		var mcpToolParamAnnotation = member.getAnnotationConsideringFieldAndGetter(McpToolParam.class);
		if (mcpToolParamAnnotation != null) {
			return mcpToolParamAnnotation.required();
		}
		var toolParamAnnotation = member.getAnnotationConsideringFieldAndGetter(ToolParam.class);
		if (toolParamAnnotation != null) {
			return toolParamAnnotation.required();
		}
		if (this.allowNullForOptionalProperties && (isOptionalType(member) || isNullableByNullness(member))
				&& !isExplicitlyRequired(member)) {
			return false;
		}
		return null;
	}

	@SuppressWarnings("deprecation") // Schema.nullable() kept for backwards compatibility
	private @Nullable Boolean checkNullable(MemberScope<?, ?> member) {
		if (member.getDeclaredType().getErasedType().isPrimitive()) {
			return false;
		}

		if (isNullableByNullness(member) || isOptionalType(member)) {
			return true;
		}

		var schemaAnnotation = member.getAnnotationConsideringFieldAndGetter(Schema.class);
		if (schemaAnnotation != null && schemaAnnotation.nullable()) {
			return true;
		}

		var mcpToolParamAnnotation = member.getAnnotationConsideringFieldAndGetter(McpToolParam.class);
		if (mcpToolParamAnnotation != null) {
			return mcpToolParamAnnotation.required() ? null : true;
		}

		var toolParamAnnotation = member.getAnnotationConsideringFieldAndGetter(ToolParam.class);
		if (toolParamAnnotation != null) {
			return toolParamAnnotation.required() ? null : true;
		}

		var propertyAnnotation = member.getAnnotationConsideringFieldAndGetter(JsonProperty.class);
		if (propertyAnnotation != null) {
			return propertyAnnotation.required() ? null : true;
		}

		if (schemaAnnotation != null && schemaAnnotation.requiredMode() == Schema.RequiredMode.NOT_REQUIRED) {
			return true;
		}

		return null;
	}

	private static boolean isOptionalType(MemberScope<?, ?> member) {
		return Optional.class.isAssignableFrom(member.getDeclaredType().getErasedType());
	}

	private static boolean isNullableByNullness(MemberScope<?, ?> member) {
		if (member instanceof FieldScope fs) {
			if (Nullness.forField(fs.getRawMember()) == Nullness.NULLABLE) {
				return true;
			}
			MethodScope getter = fs.findGetter();
			return getter != null && Nullness.forMethodReturnType(getter.getRawMember()) == Nullness.NULLABLE;
		}
		if (member instanceof MethodScope ms) {
			return Nullness.forMethodReturnType(ms.getRawMember()) == Nullness.NULLABLE;
		}
		return false;
	}

	@SuppressWarnings("deprecation") // Schema.required() kept for backwards compatibility
	private static boolean isExplicitlyRequired(MemberScope<?, ?> member) {
		var propertyAnnotation = member.getAnnotationConsideringFieldAndGetter(JsonProperty.class);
		if (propertyAnnotation != null) {
			return propertyAnnotation.required();
		}
		var schemaAnnotation = member.getAnnotationConsideringFieldAndGetter(Schema.class);
		if (schemaAnnotation != null) {
			return schemaAnnotation.requiredMode() == Schema.RequiredMode.REQUIRED || schemaAnnotation.required();
		}
		return false;
	}

}
