package com.amoah.homehq.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Set;

public final class OpenApiResponseValidator {
  private OpenApiResponseValidator() { }

  public static void main(String[] arguments) throws Exception {
    if (arguments.length != 5) {
      throw new IllegalArgumentException("Expected document, method, path, status, and media type");
    }
    ObjectMapper mapper = new ObjectMapper();
    JsonNode document = mapper.readTree(Files.readAllBytes(Paths.get(arguments[0])));
    JsonNode operation = document.path("paths").path(arguments[2]).path(arguments[1].toLowerCase(Locale.ROOT));
    if (operation.isMissingNode()) throw new IllegalArgumentException("OpenAPI operation not found");
    JsonNode response = operation.path("responses").path(arguments[3]);
    if (response.isMissingNode()) throw new IllegalArgumentException("OpenAPI response status not found");
    JsonNode content = response.path("content").path(arguments[4]);
    if (content.isMissingNode()) throw new IllegalArgumentException("OpenAPI media type not found: " + arguments[4]);

    ObjectNode schema = mapper.createObjectNode();
    schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    schema.set("$defs", document.path("components").path("schemas").deepCopy());
    JsonNode responseSchema = content.path("schema").deepCopy();
    rewriteReferences(responseSchema);
    if (responseSchema.isObject() && responseSchema.has("$ref")) {
      schema.set("$ref", responseSchema.get("$ref"));
    } else {
      ArrayNode allOf = mapper.createArrayNode().add(responseSchema);
      schema.set("allOf", allOf);
    }
    rewriteReferences(schema);

    JsonSchema compiled = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schema);
    byte[] body = readBody();
    JsonNode instance;
    if (arguments[4].startsWith("application/json")) {
      instance = mapper.readTree(body);
    } else if ("text/plain; charset=utf-8".equals(arguments[4])) {
      instance = TextNode.valueOf(new String(body, StandardCharsets.UTF_8));
    } else {
      throw new IllegalArgumentException("Unsupported validation media type: " + arguments[4]);
    }
    Set<ValidationMessage> failures = compiled.validate(instance);
    if (!failures.isEmpty()) throw new IllegalArgumentException(failures.toString());
  }

  private static void rewriteReferences(JsonNode schema) {
    if (schema.isObject()) {
      ObjectNode object = (ObjectNode) schema;
      JsonNode reference = object.get("$ref");
      if (reference != null && reference.isTextual()) {
        String value = reference.textValue();
        if (value.startsWith("#/components/schemas/")) {
          object.put("$ref", "#/$defs/" + value.substring("#/components/schemas/".length()));
        }
      }
      object.elements().forEachRemaining(OpenApiResponseValidator::rewriteReferences);
    } else if (schema.isArray()) {
      schema.elements().forEachRemaining(OpenApiResponseValidator::rewriteReferences);
    }
  }

  private static byte[] readBody() throws IOException {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    byte[] buffer = new byte[4096];
    for (int count; (count = System.in.read(buffer)) != -1;) body.write(buffer, 0, count);
    return body.toByteArray();
  }
}
