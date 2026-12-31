package com.amoah.homehq.core;

public final class QueryValueDecoderTest {
  public static void main(String[] arguments) {
    decodesEncodedSpaceAndUnicodeOnce();
    decodesEncodedReservedCharacters();
    preservesLiteralAndEncodedPlus();
    rejectsMalformedPercentEncoding();
    joinsValuesOnApi23();
  }

  private static void decodesEncodedSpaceAndUnicodeOnce() {
    Result<String, QueryValueDecoder.Error> space = QueryValueDecoder.decodePercentEncoded("North%20Bay");
    Result<String, QueryValueDecoder.Error> unicode = QueryValueDecoder.decodePercentEncoded("M%C3%BCnchen");
    Result<String, QueryValueDecoder.Error> twice = QueryValueDecoder.decodePercentEncoded("North%2520Bay");

    equal("North Bay", space.value);
    equal("München", unicode.value);
    equal("North%20Bay", twice.value);
  }

  private static void decodesEncodedReservedCharacters() {
    Result<String, QueryValueDecoder.Error> ampersand = QueryValueDecoder.decodePercentEncoded("One%26Two");
    Result<String, QueryValueDecoder.Error> equals = QueryValueDecoder.decodePercentEncoded("one%3Dtwo");

    equal("One&Two", ampersand.value);
    equal("one=two", equals.value);
  }

  private static void preservesLiteralAndEncodedPlus() {
    Result<String, QueryValueDecoder.Error> literal = QueryValueDecoder.decodePercentEncoded("one+two");
    Result<String, QueryValueDecoder.Error> encoded = QueryValueDecoder.decodePercentEncoded("one%2Btwo");

    equal("one+two", literal.value);
    equal("one+two", encoded.value);
  }

  private static void rejectsMalformedPercentEncoding() {
    Result<String, QueryValueDecoder.Error> result = QueryValueDecoder.decodePercentEncoded("invalid%2");

    if (result.isOk() || result.error != QueryValueDecoder.Error.INVALID_PERCENT_ENCODING) {
      throw new AssertionError("Expected malformed percent input to fail");
    }
  }

  private static void joinsValuesOnApi23() {
    equal("A, B", Strings.join(", ", java.util.Arrays.asList("A", "B")));
  }

  private static void equal(String expected, String actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
  }
}
