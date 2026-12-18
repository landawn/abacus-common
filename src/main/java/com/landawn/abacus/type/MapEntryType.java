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
import java.sql.Timestamp;
import java.util.AbstractMap;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.XmlEmbeddedJsonConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Clazz;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.Fraction;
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
        this(TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName));
    }

    MapEntryType(final Type<K> key, final Type<V> value) {
        super(MapType.resolvedName("Map.Entry", key, value, false));

        declaringName = MapType.resolvedName("Map.Entry", key, value, true);
        keyType = key;
        valueType = value;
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
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class<Map.Entry<K, V>> javaType() {
        return (Class) Map.Entry.class;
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
     * The declared key and value handlers also apply to this text form. For example,
     * {@code Map.Entry<String, Base64Encoded>} writes a Base64 string for the value.
     * A slot declared as {@code Object} uses the runtime type of its contents. For compatibility,
     * this method also uses the runtime handler for a raw entry slot incompatible with the declaration.
     *
     * @param x the {@code Map.Entry} object to convert, may be {@code null}
     * @return the JSON string representation of the entry, or {@code null} if the input is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Map.Entry<K, V> x) throws RuntimeException {
        return stringOfEntry(x, keyType, valueType);
    }

    static <K, V> String stringOfEntry(final Map.Entry<K, V> entry, final Type<K> keyType, final Type<V> valueType) {
        if (entry == null) {
            return null;
        }

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        Throwable failure = null;

        try {
            // A singleton Map loses named handlers such as Base64Encoded. Use the same slots
            // as serializeTo while retaining the space after the colon in the string form.
            serializeEntry(writer, entry, keyType, valueType, Utils.Json.CONFIG, true);
            return writer.toString();
        } catch (final IOException e) {
            final UncheckedIOException unchecked = new UncheckedIOException(e);
            failure = unchecked;
            throw unchecked;
        } catch (final RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            Utils.recycle(writer, failure);
        }
    }

    /**
     * Parses a JSON string to create a {@link Map.Entry} object.
     * The string must represent a JSON object with exactly one key-value pair,
     * for example {@code {"age":25}}.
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
        final Map.Entry<K, V> entry = readEntry(str, jdc, "Map.Entry");
        // A SimpleEntry property cannot accept the backing map's own node.
        return entry == null ? null : new AbstractMap.SimpleEntry<>(entry);
    }

    static <K, V> Map.Entry<K, V> readEntry(final String str, final JsonDeserConfig jdc, final String typeName) {
        if (Strings.isBlank(str) || "{}".equals(str)) {
            return null; // NOSONAR
        }

        final Map<K, V> map = Utils.Json.PARSER.deserialize(str, jdc, Clazz.<K, V> ofMap());

        if (map == null || map.isEmpty()) {
            return null; // NOSONAR
        }

        if (map.size() != 1) {
            throw new IllegalArgumentException(typeName + " JSON must contain exactly one entry, but got: " + map.size());
        }

        return map.entrySet().iterator().next();
    }

    /**
     * Appends a human-readable entry such as {@code {age:25}}, or the literal {@code null} for a null entry.
     * Each part uses its declared type handler. A non-null key or value declared as {@code Object} uses
     * its runtime type's handler, so nested maps and collections keep their usual plain-text form.
     *
     * <p>The entry delimiters add no JSON or XML quoting. For configured serialization use
     * {@link #serializeTo(CharacterWriter, Map.Entry, JsonXmlSerConfig)}. For the serialized string form,
     * see {@link #stringOf(Map.Entry)} and {@link #valueOf(String)}.</p>
     *
     * <p>When appending a non-null entry to an unbuffered {@link java.io.Writer}, this method flushes
     * its temporary buffer before returning. The caller retains ownership of the destination.</p>
     *
     * @param appendable the destination
     * @param x the entry to append, possibly {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a key or value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final Map.Entry<K, V> x) throws NullPointerException, IOException, RuntimeException {
        appendEntry(appendable, x, keyType, valueType);
    }

    static <K, V> void appendEntry(final Appendable appendable, final Map.Entry<K, V> x, final Type<K> keyType, final Type<V> valueType)
            throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
            return;
        }

        AbstractTupleType.enterAppendContainer(x);
        try {
            if (appendable instanceof Writer writer) {
                final BufferedWriter bw = Utils.appendWriter(writer);
                Throwable failure = null;

                try {
                    bw.write(SK._BRACE_L);

                    AbstractTupleType.appendElement(bw, keyType, x.getKey());
                    bw.write(SK._COLON);
                    AbstractTupleType.appendElement(bw, valueType, x.getValue());

                    bw.write(SK._BRACE_R);
                } catch (final IOException | RuntimeException | Error e) {
                    failure = e;
                    throw e;
                } finally {
                    if (bw != writer) {
                        Utils.recycle(bw, failure);
                    }
                }
            } else {
                appendable.append(SK._BRACE_L);

                AbstractTupleType.appendElement(appendable, keyType, x.getKey());
                appendable.append(SK._COLON);
                AbstractTupleType.appendElement(appendable, valueType, x.getValue());

                appendable.append(SK._BRACE_R);
            }
        } finally {
            AbstractTupleType.exitAppendContainer(x);
        }
    }

    /**
     * Writes a single-entry object, such as {@code {"age":25}}, or the literal {@code null}
     * for a null entry. The writer places no space after the colon.
     *
     * <p>String keys are quoted even with a null configuration. The handler for a key
     * declared as {@code Object} comes from its runtime class. Enum keys use their configured
     * representation, such as a name, ordinal or annotated value. The
     * {@link JsonSerConfig#setQuoteMapKey(boolean) map key setting} allows bare numeric,
     * boolean and null keys. As for ordinary maps, structured keys such as
     * {@code {{"a": 1}:2}} are an Abacus extension that strict JSON readers reject.</p>
     *
     * <p>A {@link JsonSerConfig} applies its long, decimal and date formatting options to
     * the corresponding keys. With the default {@code LONG} format, standard {@link Date}
     * and {@link Timestamp} keys use UTC text with the fractional precision needed to distinguish
     * their values. An XML writer escapes the JSON key text again for XML.</p>
     *
     * <p>The declared value handler receives the serialization settings, including its
     * null-substitution flags. An {@code Object} value uses its runtime type when non-null.
     * See the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig) embedded JSON rules}
     * for structured values. For a reference back to an active entry, circular-reference support
     * writes the literal {@code null}. Without it, the handler rejects the cycle.</p>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Map.Entry} to write, may be {@code null}
     * @param config the serialization configuration used when writing the key and value; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the entry delimiters, key, value or null literal to {@code writer} fails
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Map.Entry<K, V> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        serializeEntry(writer, x, keyType, valueType, config, false);
    }

    static <K, V> void serializeEntry(final CharacterWriter writer, final Map.Entry<K, V> x, final Type<K> keyType, final Type<V> valueType,
            final JsonXmlSerConfig<?> config, final boolean stringForm) throws NullPointerException, IOException, RuntimeException {
        if (x == null || !AbstractTupleType.enterMutableContainer(x, config)) {
            writer.write(NULL_CHAR_ARRAY);
            return;
        }

        try {
            writer.write(SK._BRACE_L);

            if (stringForm || config instanceof JsonSerConfig && config == Utils.Json.CONVERSION_CONFIG) {
                // Preserve stringOf's snapshot of both halves before a key handler can mutate the entry.
                final K key = x.getKey();
                final V value = x.getValue();
                serializeKey(writer, key, ParserUtil.containerElementType(keyType, key), config);
                writer.write(SK.COLON_SPACE);
                final Type<Object> selected = ParserUtil.containerElementType(valueType, value);
                if (value != null && selected.isCollection() && writer instanceof BufferedJsonWriter jsonWriter && config instanceof JsonSerConfig jsonConfig) {
                    // Resolve raw list elements independently, as the map writer does for this text form.
                    ParserUtil.serializeContainer(Utils.Json.PARSER, value, selected, jsonConfig, jsonWriter);
                } else {
                    AbstractTupleType.serializeSlot(writer, selected, value, config);
                }
            } else {
                serializeKey(writer, x.getKey(), keyType, config);
                writer.write(SK._COLON);
                AbstractTupleType.serializeSlot(writer, valueType, x.getValue(), config);
            }

            writer.write(SK._BRACE_R);
        } finally {
            AbstractTupleType.exitMutableContainer(x);
        }
    }

    /**
     * Writes one key using the same scalar conversion and quoting rules for maps and entries.
     * The map parser handles structured keys itself to retain its current object path.
     *
     * @param <K> the key type
     * @param writer the destination
     * @param key the key to write, possibly null
     * @param keyType the declared handler, or the runtime handler for an ordinary map
     * @param config the serialization configuration, or null for the default entry settings
     * @throws NullPointerException if the writer is null or a non-null key has no key type
     * @throws IOException if writing the key fails
     */
    @Internal
    @SuppressWarnings("unchecked")
    public static <K> void serializeKey(final CharacterWriter writer, final K key, final Type<K> keyType, final JsonXmlSerConfig<?> config) throws IOException {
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
        // Likewise, a Number slot delegates to specialized built-in numeric handlers (Long, AtomicLong, MutableLong,
        // BigDecimal, Fraction) so writeLongAsString, writeBigDecimalAsPlain and Fraction quoting match Map<Number, V>.
        final Type<?> declaredHandler = TypeFactory.effectiveHandler(keyType);
        final Type<Object> effectiveKeyType = keyType.isObject()
                || (declaredHandler.getClass() == NumberType.class && declaredHandler.javaType() == Number.class && hasSpecializedNumberKey(key.getClass()))
                        ? Type.of(key.getClass())
                        : (Type<Object>) keyType;

        if (effectiveKeyType.javaType().isEnum()) {
            // Even with a null entry config an enum key must be quoted. Only explicit unquoted
            // key mode can emit a bare number or boolean.
            serializeEnumKey(writer, key, effectiveKeyType, config instanceof JsonSerConfig jsonConfig ? jsonConfig : Utils.Json.CONFIG,
                    config == null || isQuoteMapKey);
        } else if (effectiveKeyType.isSerializable() && !(effectiveKeyType.isArray() || effectiveKeyType.isCollection())) {
            if (config instanceof JsonSerConfig jsonConfig && isConfigSensitiveKey(effectiveKeyType, jsonConfig)) {
                // Same rule as the JSON map writer: a key whose text depends on writeLongAsString, writeBigDecimalAsPlain
                // or a textual dateTimeFormat is written with its value-side text, so a Map.Entry key agrees with the
                // same key in a Map (stringOf would, for example, drop the milliseconds of a java.util.Date key).
                serializeKeyWithConfig(writer, key, effectiveKeyType, jsonConfig, isQuoteMapKey);
            } else if (isQuoteMapKey || !canWriteUnquotedKey(effectiveKeyType)) {
                writeDoubleQuotedKey(writer, quotedKeyText(writer, key, effectiveKeyType, config));
            } else {
                writer.writeCharacter(effectiveKeyType.stringOf(key));
            }
        } else {
            // Abacus accepts structural map keys as an extension. Keep the same representation
            // in a standalone entry and an entry embedded in an ordinary map.
            AbstractTupleType.serializeSlot(writer, keyType, key, config);
        }
    }

    private static boolean hasSpecializedNumberKey(final Class<?> cls) {
        return cls == Long.class || cls == AtomicLong.class || cls == MutableLong.class || cls == BigDecimal.class || cls == Fraction.class;
    }

    // Fraction reports isNumber() == true but has no unquoted JSON number form (e.g. "1/2").
    private static boolean canWriteUnquotedKey(final Type<?> keyType) {
        final Type<?> handler = TypeFactory.effectiveHandler(keyType);
        return (handler.isNumber() && !(handler instanceof FractionType)) || handler.isBoolean();
    }

    private static String quotedKeyText(final CharacterWriter writer, final Object key, final Type<Object> keyType, final JsonXmlSerConfig<?> config) {
        if (key instanceof String) {
            return keyType.stringOf(key);
        }

        // An upper-bounded wildcard delegates to the bound's handler. Check that handler
        // before deciding whether the default text would discard precision or path context.
        final Type<?> handler = TypeFactory.effectiveHandler(keyType);
        if (key instanceof Date date && config instanceof JsonSerConfig && config.getDateTimeFormat() == DateTimeFormat.LONG) {
            // Respect custom handlers and date subclasses even if they use the same Java base type.
            final Class<?> handlerClass = handler.getClass();
            if ((date.getClass() == Date.class && handlerClass == JUDateType.class) || (date.getClass() == Timestamp.class
                    && (handlerClass == TimestampType.class || handlerClass == MillisTimestampType.class || handlerClass == JUDateType.class))) {
                return Dates.formatDateKey(date);
            }
        }

        if ((config instanceof XmlEmbeddedJsonConfig || config instanceof XmlSerConfig
                || config instanceof JsonSerConfig && config.isCircularReferenceSupported())
                && (TypeFactory.isContainerWrapper(handler) || TypeFactory.isTupleHandler(handler) || TypeFactory.isJsonMapView(handler)
                        || handler instanceof SingleValueType<?> single && single.trackReferences)) {
            // Retain the enclosing cycle path and XML null policy when buffering a quoted key.
            return ParserUtil.serializeEmbeddedContainer(Utils.Json.PARSER, key, handler, rawJsonConfig(config), writer);
        }

        return keyType.stringOf(key);
    }

    private static boolean isConfigSensitiveKey(final Type<?> keyType, final JsonSerConfig config) {
        final Class<?> keyClass = keyType.javaType();

        // Preserve the handler's full timestamp and zone by default. Epoch milliseconds would
        // collapse distinct map keys and short numeric strings can be ambiguous when read back.
        return (config.isWriteLongAsString() && (keyType.isLong() || AtomicLong.class.equals(keyClass) || MutableLong.class.equals(keyClass))) //
                || (config.isWriteBigDecimalAsPlain() && BigDecimal.class.equals(keyClass)) //
                || (config.getDateTimeFormat() != DateTimeFormat.LONG && (keyType.isDate() || keyType.isCalendar() || keyType.isTemporal()
                        || keyType.isJodaDateTime() || javax.xml.datatype.XMLGregorianCalendar.class.isAssignableFrom(keyClass)));
    }

    /**
     * @throws IOException if writing the serialized key to the JSON writer fails
     */
    private static void serializeKeyWithConfig(final CharacterWriter writer, final Object key, final Type<Object> keyType, final JsonSerConfig config,
            final boolean isQuoteMapKey) throws IOException {
        final String keyText = renderJsonKeyText(key, keyType, config);

        if (ParserUtil.isQuoted(keyText, config)) {
            writePreQuotedKey(writer, keyText);
        } else if (isQuoteMapKey || !canWriteUnquotedKey(keyType)) {
            writeQuotedJsonEscapedKey(writer, keyText);
        } else {
            writer.writeCharacter(keyText);
        }
    }

    private static <K> void serializeEnumKey(final CharacterWriter writer, final K key, final Type<K> keyType, final JsonSerConfig config,
            final boolean isQuoteMapKey) throws IOException {
        // Ordinary named enums already write a quoted, escaped string. Reserve the
        // temporary writer for handlers whose output shape depends on the key.
        if (writer instanceof BufferedJsonWriter && keyType instanceof EnumType<?> enumType && enumType.jsonValueType == null
                && enumType.enumerated() == com.landawn.abacus.util.EnumType.NAME && config.getStringQuotation() != 0) {
            keyType.serializeTo(writer, key, config);
            return;
        }

        // Under noStringQuotation(), an Object-typed @JsonXmlValue can return either a plain String
        // or a structured Map/List/Bean. Render with '"' so String payloads come back pre-quoted
        // without double-escaping while structured payloads start unquoted and are escaped once below.
        @SuppressWarnings("deprecation")
        final JsonSerConfig keyConfig = config.getStringQuotation() == 0 && TypeFactory.effectiveHandler(keyType) instanceof EnumType<?> enumType
                && enumType.jsonValueType != null && enumType.wrappedType != null && enumType.wrappedType.isObject()
                        ? config.copy().setStringQuotation(SK._DOUBLE_QUOTE)
                        : config;
        final String keyText = renderJsonKeyText(key, keyType, keyConfig);

        if (ParserUtil.isQuoted(keyText, keyConfig)) {
            writePreQuotedKey(writer, keyText);
        } else if (TypeFactory.hasStructuredValue(keyType) || (keyConfig.getStringQuotation() != 0 && (keyText.startsWith("[") || keyText.startsWith("{")))) {
            // A structured @JsonXmlValue contains its own delimiters and raw JSON syntax (even under
            // noStringQuotation() where stringQuotation == 0). Escape the complete JSON text once
            // when using it as the name of a member, while leaving plain string aliases on the path below.
            writeDoubleQuotedKey(writer, keyText);
        } else if (isQuoteMapKey || !isJsonScalarLiteral(keyText)) {
            writeQuotedJsonEscapedKey(writer, keyText);
        } else {
            writer.writeCharacter(keyText);
        }
    }

    private static <K> String renderJsonKeyText(final K key, final Type<K> keyType, final JsonSerConfig config) throws IOException {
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

    // An unquoted enum alias can already contain JSON escapes. Add delimiters without
    // escaping it a second time, applying only the outer format's escaping when needed.
    private static void writeQuotedJsonEscapedKey(final CharacterWriter writer, final String jsonEscapedKeyText) throws IOException {
        writer.write(SK._DOUBLE_QUOTE);
        if (writer instanceof BufferedJsonWriter) {
            writer.write(jsonEscapedKeyText);
        } else {
            writer.writeCharacter(jsonEscapedKeyText);
        }
        writer.write(SK._DOUBLE_QUOTE);
    }

    private static void writePreQuotedKey(final CharacterWriter writer, final String quotedKeyText) throws IOException {
        if (writer instanceof BufferedJsonWriter) {
            writer.write(quotedKeyText);
        } else {
            final char quote = quotedKeyText.charAt(0);
            writer.write(quote);
            writer.writeCharacter(quotedKeyText, 1, quotedKeyText.length() - 2);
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
        return "true".equals(s) || "false".equals(s) || ParserUtil.isJsonNumber(s);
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
        return MapType.resolvedName("Map.Entry", TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName), isDeclaringName);
    }
}
