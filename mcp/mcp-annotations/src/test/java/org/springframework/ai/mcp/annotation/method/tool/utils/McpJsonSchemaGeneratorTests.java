/*
 * Copyright and licensing information for this source code can be found in
 * the NOTICE and LICENSE files distributed with this project.
 */

package org.springframework.ai.mcp.annotation.method.tool.utils;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.util.JsonHelper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link McpJsonSchemaGenerator}.
 */
class McpJsonSchemaGeneratorTests {

	private static final JsonHelper jsonHelper = new JsonHelper();

	// gh-5888: when a method parameter type transitively contains a recursive type,
	// victools emits $defs nested inside the parameter sub-schema while $ref values
	// remain root-relative ("#/$defs/<Name>"). Inlining the sub-schema under
	// properties.<paramName> would otherwise leave those $refs unresolvable.
	// The generator must hoist $defs to the outer schema root.
	@Test
	void generateSchemaForMethodWithTransitivelyRecursiveParameterTypeHoistsDefs() throws Exception {
		Method method = TestMethods.class.getDeclaredMethod("searchBooksMethod", SearchRequest.class);

		String schema = McpJsonSchemaGenerator.generateForMethodInput(method);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.has("$defs")).as("$defs must be hoisted to the outer schema root").isTrue();
		assertThat(schemaNode.get("$defs").has("RecursiveFilter")).isTrue();
		assertThat(schemaNode.at("/properties/request").has("$defs"))
			.as("$defs must not remain nested inside the parameter sub-schema")
			.isFalse();
		assertThat(schemaNode.at("/properties/request/properties/filters/items/$ref").asString())
			.isEqualTo("#/$defs/RecursiveFilter");
		assertThat(schemaNode.at("/$defs/RecursiveFilter/properties/filters/items/$ref").asString())
			.isEqualTo("#/$defs/RecursiveFilter");
	}

	// gh-5888: when two parameters share the same recursive type, the two
	// generated $defs entries collide on an identical key and value. The hoist
	// must reuse the single root entry; both parameters' $refs continue to
	// resolve to it.
	@Test
	void generateSchemaForMethodReusesRootDefsWhenCollidingDefsValuesAreEqual() throws Exception {
		Method method = TestMethods.class.getDeclaredMethod("sameOuterTwoParamsMethod", SearchRequest.class,
				SearchRequest.class);

		String schema = McpJsonSchemaGenerator.generateForMethodInput(method);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.at("/$defs").size()).isEqualTo(1);
		assertThat(schemaNode.at("/$defs").has("RecursiveFilter")).isTrue();
		assertThat(schemaNode.at("/properties/a/properties/filters/items/$ref").asString())
			.isEqualTo("#/$defs/RecursiveFilter");
		assertThat(schemaNode.at("/properties/b/properties/filters/items/$ref").asString())
			.isEqualTo("#/$defs/RecursiveFilter");
	}

	// gh-5888: when two parameters carry different recursive types that share
	// the same simple class name, victools (with Option.PLAIN_DEFINITION_KEYS)
	// emits the same $defs key for both. First-wins would silently drop the
	// second definition and leave its $ref pointing at the first definition.
	// The hoist must rename the colliding entry and rewrite the inlined
	// sub-schema's $refs to point at the new key.
	@Test
	void generateSchemaForMethodRenamesDefsAndRewritesRefsOnSimpleNameCollision() throws Exception {
		Method method = TestMethods.class.getDeclaredMethod("collidingSimpleNameMethod", OuterA.SearchRequest.class,
				OuterB.SearchRequest.class);

		String schema = McpJsonSchemaGenerator.generateForMethodInput(method);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.at("/$defs/Filter").has("properties")).isTrue();
		assertThat(schemaNode.at("/$defs/Filter_2").has("properties")).isTrue();
		assertThat(schemaNode.at("/$defs/Filter/properties").has("label")).isTrue();
		assertThat(schemaNode.at("/$defs/Filter_2/properties").has("code")).isTrue();
		assertThat(schemaNode.at("/properties/a/properties/filters/items/$ref").asString()).isEqualTo("#/$defs/Filter");
		assertThat(schemaNode.at("/properties/b/properties/filters/items/$ref").asString())
			.isEqualTo("#/$defs/Filter_2");
		assertThat(schemaNode.at("/$defs/Filter/properties/children/items/$ref").asString())
			.isEqualTo("#/$defs/Filter");
		assertThat(schemaNode.at("/$defs/Filter_2/properties/children/items/$ref").asString())
			.isEqualTo("#/$defs/Filter_2");
	}

	// gh-5888: when a sub-schema brings in several $defs entries and one of them
	// collides while a peer entry references the colliding key, the peer's $ref
	// must be rewritten too.
	@Test
	void generateSchemaForMethodRewritesPeerDefinitionRefsAfterRename() throws Exception {
		Method method = TestMethods.class.getDeclaredMethod("peerReferenceMethod", PeerA.SearchRequest.class,
				PeerB.SearchRequest.class);

		String schema = McpJsonSchemaGenerator.generateForMethodInput(method);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.at("/$defs/Filter/properties").has("label")).isTrue();
		assertThat(schemaNode.at("/$defs/Filter_2/properties").has("code")).isTrue();
		assertThat(schemaNode.at("/$defs/Wrapper").has("properties")).isTrue();
		assertThat(schemaNode.at("/$defs/Wrapper/properties/filters/items/$ref").asString())
			.isEqualTo("#/$defs/Filter_2");
		assertThat(schemaNode.at("/$defs/Wrapper/properties/nested/items/$ref").asString())
			.isEqualTo("#/$defs/Wrapper");
		assertThat(schemaNode.at("/$defs/Filter_2/properties/children/items/$ref").asString())
			.isEqualTo("#/$defs/Filter_2");
	}

	@Test
	void generateForMethodInputThrowsWhenMethodIsNull() {
		assertThatThrownBy(() -> McpJsonSchemaGenerator.generateForMethodInput(null))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("method cannot be null");
	}

	@Test
	void generateFromClassProducesValidObjectSchema() {
		String schema = McpJsonSchemaGenerator.generateFromClass(SearchRequest.class);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.get("type").asString()).isEqualTo("object");
		assertThat(schemaNode.has("properties")).isTrue();
	}

	@Test
	void generateFromTypeProducesValidObjectSchema() {
		String schema = McpJsonSchemaGenerator.generateFromType(SearchRequest.class);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.get("type").asString()).isEqualTo("object");
		assertThat(schemaNode.has("properties")).isTrue();
	}

	@Test
	void generateForOutputClassAllowsNullForOptionalAndNullableRecordProperties() {
		String schema = McpJsonSchemaGenerator.generateForOutputClass(NullableOutputRecord.class);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.get("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
		assertThat(schemaNode.has("additionalProperties")).isFalse();

		// Required non-nullable fields keep non-array scalar types and stay in required
		assertThat(schemaNode.at("/properties/requiredText/type").asString()).isEqualTo("string");
		assertThat(schemaNode.at("/properties/requiredCount/type").asString()).isEqualTo("integer");
		assertThat(schemaNode.at("/properties/optionalPrimitive/type").asString()).isEqualTo("integer");

		List<String> required = new ArrayList<>();
		schemaNode.get("required").forEach(node -> required.add(node.asString()));
		assertThat(required).containsExactlyInAnyOrder("requiredText", "requiredCount");

		// Nullable / optional reference fields allow null
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableString"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableInstant"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableAmount"), "number");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableNested"), "object");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableStatus"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/optionalString"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/optionalNested"), "object");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/jsonOptional"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/schemaNotRequired"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/schemaNullable"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/mcpToolOptional"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/toolParamOptional"), "string");
		assertThat(schemaNode.at("/properties/toolParamOptional/description").asString()).isEqualTo("Spring AI param");

		// Validate serialized payloads with MCP SDK DefaultJsonSchemaValidator
		Map<String, Object> schemaMap = jsonHelper.fromJsonToMap(schema);
		JsonSchemaValidator validator = new DefaultJsonSchemaValidator();

		NullableOutputRecord withNulls = new NullableOutputRecord("id-1", 42, 0, null, null, null, null, null,
				Optional.empty(), Optional.empty(), null, null, null, null, null);
		Object serializedNulls = jsonHelper.fromJson(jsonHelper.toJson(withNulls), Object.class);
		JsonSchemaValidator.ValidationResponse nullResponse = validator.validate(schemaMap, serializedNulls);
		assertThat(nullResponse.valid())
			.as("serialized nulls must satisfy generated output schema (schema=%s, error=%s)", schema,
					nullResponse.errorMessage())
			.isTrue();

		NullableOutputRecord populated = new NullableOutputRecord("id-1", 42, 7, "hello",
				Instant.parse("2026-01-01T12:00:00Z"), new BigDecimal("99.95"), new NestedItem("nested"),
				OutputStatus.ACTIVE, Optional.of("opt"), Optional.of(new NestedItem("opt-nested")), "jp", "sn", "sn2",
				"mcp", "tp");
		Object serializedPopulated = jsonHelper.fromJson(jsonHelper.toJson(populated), Object.class);
		JsonSchemaValidator.ValidationResponse populatedResponse = validator.validate(schemaMap, serializedPopulated);
		assertThat(populatedResponse.valid())
			.as("serialized populated values must satisfy generated output schema: %s",
					populatedResponse.errorMessage())
			.isTrue();

		// Omitted optional properties also satisfy the schema
		Map<String, Object> omittedOptionals = Map.of("requiredText", "id-1", "requiredCount", 42);
		JsonSchemaValidator.ValidationResponse omittedResponse = validator.validate(schemaMap, omittedOptionals);
		assertThat(omittedResponse.valid())
			.as("omitted optional fields must satisfy generated output schema: %s", omittedResponse.errorMessage())
			.isTrue();

		// Null for a required non-nullable property must still fail validation
		Map<String, Object> invalidNullRequired = new LinkedHashMap<>();
		invalidNullRequired.put("requiredText", null);
		invalidNullRequired.put("requiredCount", 42);
		assertThat(validator.validate(schemaMap, invalidNullRequired).valid()).isFalse();
	}

	@Test
	void generateForOutputClassAllowsNullForPojoNullableFieldAndGetter() {
		String schema = McpJsonSchemaGenerator.generateForOutputClass(NullableOutputPojo.class);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.at("/properties/requiredName/type").asString()).isEqualTo("string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableField"), "string");
		assertAllowsNullType(schemaNode, schemaNode.at("/properties/nullableGetterOnly"), "string");

		List<String> required = new ArrayList<>();
		schemaNode.get("required").forEach(node -> required.add(node.asString()));
		assertThat(required).containsExactly("requiredName");

		Map<String, Object> schemaMap = jsonHelper.fromJsonToMap(schema);
		JsonSchemaValidator validator = new DefaultJsonSchemaValidator();
		Object serialized = jsonHelper.fromJson(jsonHelper.toJson(new NullableOutputPojo("alice", null, null)),
				Object.class);
		JsonSchemaValidator.ValidationResponse response = validator.validate(schemaMap, serialized);
		assertThat(response.valid()).as("POJO with null fields must validate: %s", response.errorMessage()).isTrue();
	}

	@Test
	void generateForOutputClassAllowsNullForRecursiveNullableReference() {
		String schema = McpJsonSchemaGenerator.generateForOutputClass(NullableTreeNode.class);
		Map<String, Object> schemaMap = jsonHelper.fromJsonToMap(schema);
		JsonSchemaValidator validator = new DefaultJsonSchemaValidator();

		NullableTreeNode leaf = new NullableTreeNode("root", null);
		Object serializedLeaf = jsonHelper.fromJson(jsonHelper.toJson(leaf), Object.class);
		JsonSchemaValidator.ValidationResponse leafResponse = validator.validate(schemaMap, serializedLeaf);
		assertThat(leafResponse.valid())
			.as("recursive node with null child must validate (schema=%s, error=%s)", schema,
					leafResponse.errorMessage())
			.isTrue();

		NullableTreeNode nested = new NullableTreeNode("root", new NullableTreeNode("child", null));
		Object serializedNested = jsonHelper.fromJson(jsonHelper.toJson(nested), Object.class);
		JsonSchemaValidator.ValidationResponse nestedResponse = validator.validate(schemaMap, serializedNested);
		assertThat(nestedResponse.valid())
			.as("recursive node with non-null child must validate: %s", nestedResponse.errorMessage())
			.isTrue();
	}

	@Test
	void generateFromClassAndTypeKeepScalarTypesForOptionalAndNullableProperties() {
		for (String schema : List.of(McpJsonSchemaGenerator.generateFromClass(NullableElicitForm.class),
				McpJsonSchemaGenerator.generateFromType(NullableElicitForm.class))) {
			JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

			assertThat(schemaNode.at("/properties/name/type").isString()).isTrue();
			assertThat(schemaNode.at("/properties/name/type").asString()).isEqualTo("string");
			assertThat(schemaNode.at("/properties/nickname/type").isString()).isTrue();
			assertThat(schemaNode.at("/properties/nickname/type").asString()).isEqualTo("string");
			assertThat(schemaNode.at("/properties/alias/type").isString()).isTrue();
			assertThat(schemaNode.at("/properties/alias/type").asString()).isEqualTo("string");
			assertThat(schemaNode.at("/properties/description/type").isString()).isTrue();
			assertThat(schemaNode.at("/properties/description/type").asString()).isEqualTo("string");

			List<String> required = new ArrayList<>();
			schemaNode.get("required").forEach(node -> required.add(node.asString()));
			assertThat(required).containsExactly("name");
		}
	}

	@Test
	void generateForMethodInputKeepsNonNullableTypesForNullableInputFields() throws Exception {
		Method method = TestMethods.class.getDeclaredMethod("nullableInputMethod", NullableInputRequest.class);

		String schema = McpJsonSchemaGenerator.generateForMethodInput(method);
		JsonNode schemaNode = jsonHelper.fromJson(schema, JsonNode.class);

		assertThat(schemaNode.at("/properties/request/properties/query/type").asString()).isEqualTo("string");
		assertThat(schemaNode.at("/properties/request/properties/cursor/type").asString()).isEqualTo("string");
		List<String> required = new ArrayList<>();
		schemaNode.at("/properties/request/required").forEach(node -> required.add(node.asString()));
		assertThat(required).containsExactly("query");
	}

	private static void assertAllowsNullType(JsonNode rootSchema, JsonNode propertyNode, String expectedType) {
		JsonNode targetNode = propertyNode;
		if (targetNode.has("$ref")) {
			String ref = targetNode.get("$ref").asString();
			assertThat(ref).startsWith("#/$defs/");
			targetNode = rootSchema.at(ref.substring(1));
		}
		JsonNode typeNode = targetNode.get("type");
		if (typeNode != null && typeNode.isArray()) {
			List<String> types = new ArrayList<>();
			typeNode.forEach(node -> types.add(node.asString()));
			assertThat(types).containsExactlyInAnyOrder(expectedType, "null");
			return;
		}
		JsonNode anyOfNode = targetNode.get("anyOf");
		assertThat(anyOfNode).as("expected nullable type array or anyOf on %s", targetNode).isNotNull();
		boolean hasNull = false;
		boolean hasExpected = false;
		for (JsonNode option : anyOfNode) {
			if ("null".equals(option.path("type").asString())) {
				hasNull = true;
			}
			else if (expectedType.equals(option.path("type").asString()) || option.has("$ref")) {
				hasExpected = true;
			}
		}
		assertThat(hasNull).as("anyOf must include null on %s", targetNode).isTrue();
		assertThat(hasExpected).as("anyOf must include %s or $ref on %s", expectedType, targetNode).isTrue();
	}

	enum OutputStatus {

		ACTIVE, INACTIVE

	}

	record NestedItem(String name) {
	}

	record NullableTreeNode(String label, @Nullable NullableTreeNode next) {
	}

	record NullableOutputRecord(String requiredText, int requiredCount,
			@JsonProperty(required = false) int optionalPrimitive, @Nullable String nullableString,
			@Nullable Instant nullableInstant, @Nullable BigDecimal nullableAmount, @Nullable NestedItem nullableNested,
			@Nullable OutputStatus nullableStatus, Optional<String> optionalString, Optional<NestedItem> optionalNested,
			@JsonProperty(required = false) String jsonOptional,
			@Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) String schemaNotRequired,
			@Schema(nullable = true, requiredMode = Schema.RequiredMode.NOT_REQUIRED) String schemaNullable,
			@McpToolParam(required = false) String mcpToolOptional,
			@ToolParam(required = false, description = "Spring AI param") String toolParamOptional) {
	}

	static class NullableOutputPojo {

		private final String requiredName;

		private final @Nullable String nullableField;

		private final String nullableGetterOnly;

		NullableOutputPojo(String requiredName, @Nullable String nullableField, @Nullable String nullableGetterOnly) {
			this.requiredName = requiredName;
			this.nullableField = nullableField;
			this.nullableGetterOnly = nullableGetterOnly;
		}

		public String getRequiredName() {
			return this.requiredName;
		}

		public @Nullable String getNullableField() {
			return this.nullableField;
		}

		public @Nullable String getNullableGetterOnly() {
			return this.nullableGetterOnly;
		}

	}

	static class TestMethods {

		public void searchBooksMethod(SearchRequest request) {
		}

		public void sameOuterTwoParamsMethod(SearchRequest a, SearchRequest b) {
		}

		public void collidingSimpleNameMethod(OuterA.SearchRequest a, OuterB.SearchRequest b) {
		}

		public void peerReferenceMethod(PeerA.SearchRequest a, PeerB.SearchRequest b) {
		}

		public void nullableInputMethod(NullableInputRequest request) {
		}

	}

	record NullableInputRequest(String query, @Nullable String cursor) {
	}

	record NullableElicitForm(String name, @Nullable String nickname, @JsonProperty(required = false) String alias,
			@Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) String description) {
	}

	record RecursiveFilter(String field, String operator, List<RecursiveFilter> filters) {
	}

	record SearchRequest(List<RecursiveFilter> filters, int limit) {
	}

	static class OuterA {

		record Filter(String label, List<Filter> children) {
		}

		record SearchRequest(List<Filter> filters, int limit) {
		}

	}

	static class OuterB {

		record Filter(String code, List<Filter> children) {
		}

		record SearchRequest(List<Filter> filters, int limit) {
		}

	}

	static class PeerA {

		record Filter(String label, List<Filter> children) {
		}

		record SearchRequest(List<Filter> filters) {
		}

	}

	static class PeerB {

		record Filter(String code, List<Filter> children) {
		}

		record Wrapper(List<Filter> filters, List<Wrapper> nested) {
		}

		record SearchRequest(Wrapper wrapper) {
		}

	}

}
