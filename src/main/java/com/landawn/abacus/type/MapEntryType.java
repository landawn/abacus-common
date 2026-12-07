/*
 * Copyright (C) 2017 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.type;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Clazz;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.Map.Entry} objects with generic key and value types.
 * This class handles serialization and deserialization of {@code Map.Entry} instances,
 * converting them to and from a single-entry JSON object representation (e.g., {@code {"key":value}}).
 *
 * @param <K> the key type
 * @param <V> the value type
 */
@SuppressWarnings("java:S2160")
public class MapEntryType<K, V> extends AbstractType<Map.Entry<K, V>> {

    private final String declaringName;

    @SuppressWarnings("rawtypes")
    private final Class<Map.Entry<K, V>> typeClass = (Class) Map.Entry.class; //NOSONAR

    private final Type<K> keyType;

    private final Type<V> valueType;

    private final List<Type<?>> parameterTypes;

    private final JsonDeserConfig jdc;

    /**
     * Package-private constructor for {@code MapEntryType}.
     * This constructor is called by the {@code TypeFactory} to create
     * {@code Map.Entry<K, V>} type instances.
     *
     * @param keyTypeName the name of the key type parameter
     * @param valueTypeName the name of the value type parameter
     * @throws IllegalArgumentException if {@code keyTypeName} or {@code valueTypeName} is {@code null}, blank, or
     *         structurally invalid.
     */
    MapEntryType(final String keyTypeName, final String valueTypeName) throws IllegalArgumentException {
        super(getTypeName(keyTypeName, valueTypeName, false));

        declaringName = getTypeName(keyTypeName, valueTypeName, true);
        keyType = TypeFactory.getType(keyTypeName);
        valueType = TypeFactory.getType(valueTypeName);
        parameterTypes = List.of(keyType, valueType);
        jdc = JsonDeserConfig.create().setMapKeyType(keyType).setMapValueType(valueType);
    }

    /**
     * Returns the declaring name of this {@code MapEntry} type.
     * The declaring name uses simple (non-fully-qualified) class names for the key and value
     * type parameters; the wrapper is rendered as {@code "Map.Entry"}.
     *
     * @return the declaring name in the format {@code "Map.Entry<KeyDeclaringName, ValueDeclaringName>"}
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the {@link Class} object representing the {@code Map.Entry} type.
     *
     * @return {@code Map.Entry.class}
     */
    @Override
    public Class<Map.Entry<K, V>> javaType() {
        return typeClass;
    }

    /**
     * Returns the parameter types for this generic {@code Map.Entry} type.
     * The list always contains exactly two elements: the key type at index 0
     * and the value type at index 1.
     *
     * @return an immutable two-element list containing the key type and the value type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this is a parameterized type.
     * Always returns {@code true} because {@code Map.Entry} is parameterized with key and value types.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Converts a {@link Map.Entry} object to its JSON string representation.
     * The entry is serialized as a single-pair JSON object, e.g., {@code {"age": 25}}.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Map.Entry} object to convert, may be {@code null}
     * @return the JSON string representation of the entry, or {@code null} if the input is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Map.Entry<K, V> x) throws RuntimeException {
        return (x == null) ? null : Utils.jsonParser.serialize(Collections.singletonMap(x.getKey(), x.getValue()), Utils.jsc);
    }

    /**
     * Parses a JSON string to create a {@link Map.Entry} object.
     * The string must represent a JSON object with exactly one key-value pair,
     * for example {@code {"age":25}}.
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * <p>The entry is a new mutable {@link AbstractMap.SimpleEntry}, so it can be stored in a slot declared either as
     * {@code Map.Entry} or as {@code AbstractMap.SimpleEntry} (both are handled by this type).</p>
     *
     * @param str the JSON string to parse; may be {@code null}, empty, blank, or {@code "{}"}
     * @return the parsed entry (an {@code AbstractMap.SimpleEntry}), or {@code null} if the input is {@code null},
     *         empty, blank, or an empty JSON object ({@code "{}"})
     * @throws IllegalArgumentException if the JSON object contains more than one entry.
     * @throws ParsingException if {@code str} is not a JSON object: a JSON array, a
     *         bare scalar and trailing content after the object are all reported this way
     * @throws RuntimeException if a key or value cannot be converted to the declared key/value type (for example
     *         {@code NumberFormatException} for a non-numeric value in a {@code Map.Entry<String, Integer>}).
     *         A duplicate key is not detected: the last value wins.
     * @see #valueOf(Object)
     * @see #stringOf(Map.Entry)
     */
    @MayReturnNull
    @Override
    public Map.Entry<K, V> valueOf(final String str) throws IllegalArgumentException, ParsingException, RuntimeException {
        if (Strings.isBlank(str) || "{}".equals(str)) {
            return null; // NOSONAR
        }

        final Map<K, V> map = Utils.jsonParser.deserialize(str, jdc, Clazz.<K, V> ofMap());

        if (map == null || map.isEmpty()) {
            return null; // NOSONAR
        }

        if (map.size() != 1) {
            throw new IllegalArgumentException("Map.Entry JSON must contain exactly one entry, but got: " + map.size());
        }

        // TypeFactory maps AbstractMap.SimpleEntry to this type as well; the parsed map's own node is no SimpleEntry.
        return new AbstractMap.SimpleEntry<>(map.entrySet().iterator().next());
    }

    /**
     * Appends the {@code toString()}-style string representation of a {@link Map.Entry} to an {@link Appendable},
     * in the form {@code {key:value}}, with the key and value rendered according to their respective type handlers.
     * When the {@code Appendable} is a {@link java.io.Writer}, a buffered wrapper is used
     * for better I/O performance.
     * If the entry is {@code null}, the literal string {@code "null"} is appended.
     * <p>
     * Both the key and the value are appended by their declared type handlers. When a declared type is {@code Object}
     * the handler of that entry half's runtime class is used instead via {@link AbstractTupleType#appendElement},
     * matching {@link MapType#appendTo} and {@link #serializeTo(CharacterWriter, Map.Entry, JsonXmlSerConfig)}, so a
     * map, collection or bean key or value keeps the {@code toString()}-style form rather than falling back to
     * {@code ObjectType}'s JSON {@code stringOf}.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} produces the JSON/XML
     * serialized form (applying string quotation and character escaping per the serialization config) and is used by the
     * JSON/XML serializers.
     *
     * @param appendable the target to write to
     * @param x the {@code Map.Entry} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the entry delimiters, key, value or null literal fails, or flushing the temporary writer fails
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     * @implNote
     * This method appends a string representation of {@code x} to {@code appendable} (the literal {@code "null"} for a
     * {@code null} value). Conceptually this is the human-readable form produced by {@code toString()}, <i>not</i> the
     * value returned by {@code stringOf}, which is a formatted, serializable representation (typically a JSON string)
     * that {@link #valueOf(String)} can convert back into an equivalent value. For values whose nested structure makes
     * the two forms differ (collections, maps, arrays), {@code appendTo} emits the unquoted, {@code toString()}-style
     * form; it is therefore not, in the general contract, a plain
     * {@code appendable.append(x == null ? NULL_STRING : stringOf(x))}. (For value types whose human-readable and
     * serialized forms coincide, the appended text is naturally identical to {@code stringOf(x)}.)
     */
    @Override
    public void appendTo(final Appendable appendable, final Map.Entry<K, V> x) throws NullPointerException, IOException, RuntimeException {
        appendEntry(appendable, x, keyType, valueType);
    }

    static <K, V> void appendEntry(final Appendable appendable, final Map.Entry<K, V> x, final Type<K> keyType, final Type<V> valueType)
            throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            if (appendable instanceof Writer writer) {
                final boolean isBufferedWriter = IOUtil.isBufferedWriter(writer);
                final Writer bw = isBufferedWriter ? writer : Objectory.createBufferedWriter(writer);
                Throwable failure = null;

                try {
                    bw.write(SK._BRACE_L);

                    AbstractTupleType.appendElement(bw, keyType, x.getKey());
                    bw.write(SK._COLON);
                    AbstractTupleType.appendElement(bw, valueType, x.getValue());

                    bw.write(SK._BRACE_R);

                    if (!isBufferedWriter) {
                        bw.flush();
                    }
                } catch (final IOException | RuntimeException | Error e) {
                    failure = e;
                    throw e;
                } finally {
                    if (!isBufferedWriter) {
                        Utils.recycle((BufferedWriter) bw, failure);
                    }
                }
            } else {
                appendable.append(SK._BRACE_L);

                AbstractTupleType.appendElement(appendable, keyType, x.getKey());
                appendable.append(SK._COLON);
                AbstractTupleType.appendElement(appendable, valueType, x.getValue());

                appendable.append(SK._BRACE_R);
            }
        }
    }

    /**
     * Writes the JSON representation of a {@link Map.Entry} to a {@link CharacterWriter}.
     * The entry is formatted as a single-pair JSON object, with the key and value serialized
     * using their respective type handlers and the provided configuration.
     * If the entry is {@code null}, the literal {@code "null"} character array is written.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes the serialized form of {@code x} to the
     * {@code CharacterWriter}. Map-key quoting follows JSON key rules (string keys remain quoted even when
     * {@code config} is {@code null}); the value is delegated to its type handler with the supplied config.
     * A key whose declared type is {@code Object} (a raw {@code Map.Entry}) or another type served by the generic object
     * handler (e.g. {@code Serializable}) is quoted by the rule of its runtime class, as the JSON map writer quotes every
     * key of a {@code Map}.
     * A key whose type is not serializable (a map, bean or collection key, e.g. {@code Map.Entry<Map<String, Integer>, Integer>})
     * is written as raw structure, like a value: the entry {@code ({a=1}, 2)} becomes {@code {{"a": 1}:2}}, as the JSON
     * map writer writes the same key of a {@code Map}. This library reads it back, but it is not strict JSON (an object
     * key must be a string), so a strict JSON reader rejects it.
     * Under a {@code JsonSerConfig}, a key whose text depends on {@code writeLongAsString} (a long key),
     * {@code writeBigDecimalAsPlain} (a {@code BigDecimal} key) or a {@code dateTimeFormat} other than
     * {@code LONG} (a date/time key) is written with that configured text, exactly as the JSON map writer writes the
     * same key of a {@code Map}.
     * It is the streaming counterpart of {@code stringOf}
     * and is invoked by the JSON/XML serializers.
     * <p>
     * The value is written by {@code AbstractTupleType.serializeSlot}, the same slot writer the Pair/Triple/Tuple
     * and optional handlers use. For an {@code Object}-typed value slot
     * ({@code Map.Entry<K, Object>}) that handler is the generic object type, which dispatches on the runtime type of
     * the value: a scalar keeps its JSON shape ({@code entry("k", 1)} is written as {@code {"k":1}} and reads back as
     * an {@code Integer}), a {@code Date}/temporal value honours the config's {@code DateTimeFormat}, and a map, bean or
     * collection value is written as structural JSON under a {@code JsonSerConfig} (as escaped text under an XML
     * config). The output therefore agrees with {@link #stringOf(Map.Entry)}, which goes through the map serializer,
     * and with a {@code Map<K, Object>} property holding the same value.
     * <p>
     * Map-key quoting: an enum key is always written as a quoted JSON string (its name, or its ordinal for an
     * {@code ORDINAL} enum type) unless the config is a {@code JsonSerConfig} with {@code quoteMapKey == false}. On a
     * non-JSON writer (an XML config), a string key is first JSON-escaped and then XML-escaped, so the XML-decoded text
     * is valid JSON; the value slot is written by its own handler and is not JSON-escaped the same way.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML (quoted and escaped),
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Map.Entry} to write, may be {@code null}
     * @param config the serialization configuration used when writing the key and value; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the entry delimiters, key, value or null literal to {@code writer} fails
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Map.Entry<K, V> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        serializeEntry(writer, x, keyType, valueType, config);
    }

    static <K, V> void serializeEntry(final CharacterWriter writer, final Map.Entry<K, V> x, final Type<K> keyType, final Type<V> valueType,
            final JsonXmlSerConfig<?> config) throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACE_L);

            serializeKey(writer, x.getKey(), keyType, config);
            writer.write(SK._COLON);
            // The same slot writer the Pair/Triple/Tuple/optional handlers use: a declared handler that is not
            // serializable (a map, bean or collection value type) would quote its whole JSON rendering as one string,
            // which disagrees with this type's own stringOf and with a Map<K, V> property holding the same value.
            AbstractTupleType.serializeSlot(writer, valueType, x.getValue(), config);

            writer.write(SK._BRACE_R);
        }
    }

    /**
     * @throws IOException if writing the serialized key to the JSON writer fails
     */
    @SuppressWarnings("unchecked")
    static <K> void serializeKey(final CharacterWriter writer, final K key, final Type<K> keyType, final JsonXmlSerConfig<?> config) throws IOException {
        final boolean isQuoteMapKey = config instanceof JsonSerConfig jsonConfig ? jsonConfig.isQuoteMapKey() : config != null;

        if (key == null) {
            if (isQuoteMapKey) {
                writer.write(SK._DOUBLE_QUOTE);
                writer.write(NULL_CHAR_ARRAY);
                writer.write(SK._DOUBLE_QUOTE);
            } else {
                writer.write(NULL_CHAR_ARRAY);
            }
            return;
        }

        // An Object-typed key (a raw Map.Entry) is judged by its runtime handler, as the JSON map writer judges every
        // key: the generic object handler is not serializable, so the key would otherwise be written in its value form
        // (an unquoted 5, a bare string under a null config) and the map-key quoting rule would never apply.
        final Type<Object> effectiveKeyType = keyType.isObject() ? Type.of(key.getClass()) : (Type<Object>) keyType;

        if (effectiveKeyType.javaType().isEnum()) {
            // Review 2026-11-28: a null config quotes an enum key too ({"0":5} for an ORDINAL enum, as documented); only a
            // JsonSerConfig with quoteMapKey(false) writes a numeric ordinal unquoted.
            serializeEnumKey(writer, key, effectiveKeyType, config instanceof JsonSerConfig jsonConfig ? jsonConfig : Utils.jsc,
                    config == null || isQuoteMapKey);
        } else if (effectiveKeyType.isSerializable() && !(effectiveKeyType.isArray() || effectiveKeyType.isCollection())) {
            if (config instanceof JsonSerConfig jsonConfig && isConfigSensitiveKey(effectiveKeyType, jsonConfig)) {
                // Same rule as the JSON map writer: a key whose text depends on writeLongAsString, writeBigDecimalAsPlain
                // or a textual dateTimeFormat is written with its value-side text, so a Map.Entry key agrees with the
                // same key in a Map (stringOf would, for example, drop the milliseconds of a java.util.Date key).
                serializeKeyWithConfig(writer, key, effectiveKeyType, jsonConfig, isQuoteMapKey);
            } else if (isQuoteMapKey || !(effectiveKeyType.isNumber() || effectiveKeyType.isBoolean())) {
                writeDoubleQuotedKey(writer, effectiveKeyType.stringOf(key));
            } else {
                writer.writeCharacter(effectiveKeyType.stringOf(key));
            }
        } else {
            // Behaviour change: a key whose type is not serializable (a map, bean or collection key) is written as raw
            // structure ({{"a": 1}:2}) by the same slot writer as the value. It used to be quoted as one JSON string, but
            // only here: the JSON map writer, stringOf and an entry inside a List already wrote such a key raw. The
            // library reads both forms back; neither is strict JSON for structured keys, which have no JSON form.
            AbstractTupleType.serializeSlot(writer, keyType, key, config);
        }
    }

    private static boolean isConfigSensitiveKey(final Type<?> keyType, final JsonSerConfig config) {
        final Class<?> keyClass = keyType.javaType();

        return (config.isWriteLongAsString() && (keyType.isLong() || AtomicLong.class.equals(keyClass) || MutableLong.class.equals(keyClass))) //
                || (config.isWriteBigDecimalAsPlain() && BigDecimal.class.equals(keyClass)) //
                || (config.getDateTimeFormat() != DateTimeFormat.LONG
                        && (keyType.isDate() || keyType.isCalendar() || keyType.isTemporal() || keyType.isJodaDateTime()
                        // As JsonParserImpl.isDateTimeKeyType: an XMLGregorianCalendar key of a Map honours a
                        // textual dateTimeFormat, so the same key of a Map.Entry must too.
                                || javax.xml.datatype.XMLGregorianCalendar.class.isAssignableFrom(keyClass)));
    }

    /**
     * @throws IOException if writing the serialized key to the JSON writer fails
     */
    private static void serializeKeyWithConfig(final CharacterWriter writer, final Object key, final Type<Object> keyType, final JsonSerConfig config,
            final boolean isQuoteMapKey) throws IOException {
        final String keyText = renderJsonKeyText(key, keyType, config);

        if (ParserUtil.isQuoted(keyText, config)) {
            writePreQuotedKey(writer, keyText);
        } else if (isQuoteMapKey || !(keyType.isNumber() || keyType.isBoolean())) {
            writeQuotedJsonEscapedKey(writer, keyText);
        } else {
            writer.writeCharacter(keyText);
        }
    }

    private static void serializeEnumKey(final CharacterWriter writer, final Object key, final Type<Object> keyType, final JsonSerConfig config,
            final boolean isQuoteMapKey) throws IOException {
        final String keyText = renderJsonKeyText(key, keyType, config);

        if (ParserUtil.isQuoted(keyText, config)) {
            writePreQuotedKey(writer, keyText);
        } else if (isQuoteMapKey || !isJsonScalarLiteral(keyText)) {
            writeQuotedJsonEscapedKey(writer, keyText);
        } else {
            writer.writeCharacter(keyText);
        }
    }

    private static String renderJsonKeyText(final Object key, final Type<Object> keyType, final JsonSerConfig config) throws IOException {
        final BufferedJsonWriter keyWriter = Objectory.createBufferedJsonWriter();
        Throwable failure = null;

        try {
            keyType.serializeTo(keyWriter, key, config);
            return keyWriter.toString();
        } catch (final IOException | RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            Utils.recycle(keyWriter, failure);
        }
    }

    /**
     * Writes {@code jsonEscapedKeyText} - key text that {@code renderJsonKeyText} already JSON-escaped but did not quote
     * (a {@code noStringQuotation()} config) - in double quotes, without JSON-escaping it a second time (review
     * 2026-11-28: a backslash in an enum alias was doubled and the key no longer read back).
     */
    private static void writeQuotedJsonEscapedKey(final CharacterWriter writer, final String jsonEscapedKeyText) throws IOException {
        writePreQuotedKey(writer, SK.DOUBLE_QUOTE + jsonEscapedKeyText + SK.DOUBLE_QUOTE);
    }

    private static void writePreQuotedKey(final CharacterWriter writer, final String quotedKeyText) throws IOException {
        if (writer instanceof BufferedJsonWriter) {
            writer.write(quotedKeyText);
        } else {
            final char quote = quotedKeyText.charAt(0);
            writer.write(quote);
            writer.writeCharacter(quotedKeyText.substring(1, quotedKeyText.length() - 1));
            writer.write(quote);
        }
    }

    private static void writeDoubleQuotedKey(final CharacterWriter writer, final String rawKeyText) throws IOException {
        writer.write(SK._DOUBLE_QUOTE);
        if (writer instanceof BufferedJsonWriter || rawKeyText == null) {
            writer.writeCharacter(rawKeyText);
        } else {
            // JSON-escape interior quotes/backslashes before delegating to non-JSON CharacterWriters (e.g. XML/CSV),
            // so XML entity decoding restores valid JSON string syntax instead of unescaped interior quotes.
            final BufferedJsonWriter jsonEscaper = Objectory.createBufferedJsonWriter();
            Throwable failure = null;
            String jsonEscaped;
            try {
                jsonEscaper.writeCharacter(rawKeyText);
                jsonEscaped = jsonEscaper.toString();
            } catch (final IOException | RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                Utils.recycle(jsonEscaper, failure);
            }
            writer.writeCharacter(jsonEscaped);
        }
        writer.write(SK._DOUBLE_QUOTE);
    }

    static boolean isJsonScalarLiteral(final String s) {
        if (Strings.isEmpty(s)) {
            return false;
        }
        if ("true".equals(s) || "false".equals(s)) {
            return true;
        }
        int i = 0;
        final int len = s.length();
        if (s.charAt(0) == '-') {
            if (len == 1) {
                return false;
            }
            i = 1;
        }
        if (s.charAt(i) == '0') {
            i++;
            if (i < len && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                return false;
            }
        } else if (s.charAt(i) >= '1' && s.charAt(i) <= '9') {
            while (i < len && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                i++;
            }
        } else {
            return false;
        }
        if (i < len && s.charAt(i) == '.') {
            i++;
            if (i == len || s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
            while (i < len && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                i++;
            }
        }
        if (i < len && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            if (i < len && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                i++;
            }
            if (i == len || s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
            while (i < len && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                i++;
            }
        }
        return i == len;
    }

    /**
     * Generates the type name for a {@code Map.Entry} with the specified key and value types.
     *
     * @param keyTypeName the name of the key type
     * @param valueTypeName the name of the value type
     * @param isDeclaringName {@code true} to use declaring (simple) names; {@code false} for canonical names
     * @return the formatted type name string, e.g. {@code "Map.Entry<String, Integer>"}
     * @throws IllegalArgumentException if {@code keyTypeName} or {@code valueTypeName} is {@code null}, blank, or
     *         structurally invalid.
     */
    protected static String getTypeName(final String keyTypeName, final String valueTypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return "Map.Entry" + SK.LESS_THAN + TypeFactory.getType(keyTypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(valueTypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return "Map.Entry" + SK.LESS_THAN + TypeFactory.getType(keyTypeName).name() + SK.COMMA_SPACE + TypeFactory.getType(valueTypeName).name()
                    + SK.GREATER_THAN;
        }
    }
}
