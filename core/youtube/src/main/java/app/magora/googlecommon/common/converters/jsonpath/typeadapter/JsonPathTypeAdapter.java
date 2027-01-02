package app.magora.googlecommon.common.converters.jsonpath.typeadapter;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.ParseContext;
import com.jayway.jsonpath.PathNotFoundException;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import app.magora.googlecommon.common.converters.jsonpath.JsonPathObj;
import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.mylogger.Log;
import app.magora.googlecommon.common.converters.jsonpath.JsonPath;
import app.magora.googlecommon.common.helpers.ReflectionHelper;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class JsonPathTypeAdapter<T> {
    private static final String TAG = JsonPathTypeAdapter.class.getSimpleName();
    private final ParseContext mParser;
    private final Class<?> mType;
    private final Map<Class<?>, List<Binding>> mBindings = new ConcurrentHashMap<>();
    private volatile int mStreamingFilterState; // 0 = unknown, 1 = enabled, -1 = disabled

    public JsonPathTypeAdapter(ParseContext parser, Class<?> type) {
        mParser = parser;
        mType = type;
    }

    public JsonPathTypeAdapter(ParseContext parser, Type type) {
        mParser = parser;
        mType = (Class<?>) type;
    }

    @SuppressWarnings("unchecked")
    public final T read(InputStream is) {
        is = process(is);

        Object parsedRoot = null;
        String[] jsonPath = getJsonPath(getGenericType());

        if (jsonPath != null) { // annotation on the same collection class
            DocumentContext parser = mParser.parse(is);
            for (String path : jsonPath) {
                try {
                    parsedRoot = parser.read(path).toString();
                    break;
                } catch (PathNotFoundException e) {
                    Log.e(TAG, e.getMessage());
                }
            }
        } else { // annotation on field: stream directly with dead ad/telemetry subtree pruning
            try {
                int state = mStreamingFilterState;
                if (state == 0) {
                    state = mParser.parse("{}").configuration().jsonProvider().getClass() == GsonJsonProvider.class ? 1 : -1;
                    mStreamingFilterState = state;
                }
                if (state == 1) {
                    parsedRoot = SwarJsonScanner.parseFiltered(is);
                } else {
                    parsedRoot = Helpers.toString(is);
                }
            } catch (Exception e) {
                Log.d(TAG, "Streaming filtered JSON parse fallback: %s", e.getMessage());
                parsedRoot = null;
            }
        }

        return (T) readType(getGenericType(), parsedRoot);
    }

    /**
     * Enable additional processing like skipping first line etc
     */
    protected InputStream process(InputStream is) {
        return is;
    }

    private Class<?> getGenericType() {
        return mType;
    }

    private Object readType(Class<?> type, Object jsonContent) {
        if (type == null || jsonContent == null) {
            return null;
        }

        Object obj = null;
        boolean done = false;

        try {
            Constructor<?> constructor = type.getConstructor();
            obj = constructor.newInstance();

            DocumentContext parser = jsonContent instanceof String
                    ? mParser.parse((String) jsonContent) : mParser.parse(jsonContent);

            for (Binding binding : getBindings(type)) {
                boolean result = processField(binding, obj, parser);

                // At least one field is set
                if (result) {
                    done = true;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return done ? obj : null;
    }

    private List<Binding> getBindings(Class<?> type) {
        List<Binding> bindings = mBindings.get(type);
        if (bindings == null) {
            bindings = new ArrayList<>();
            for (Field field : ReflectionHelper.getAllFields(type)) {
                JsonPath annotation = field.getAnnotation(JsonPath.class);
                if (annotation != null) {
                    field.setAccessible(true);
                    bindings.add(new Binding(field, annotation.value()));
                }
            }
            mBindings.put(type, bindings);
        }
        return bindings;
    }

    private static final class Binding {
        private static final Pattern SIMPLE_PATH = Pattern.compile("\\$(?:\\.\\w+(?:\\[\\d+\\])?)+|\\$\\[\\d+\\](?:\\.\\w+(?:\\[\\d+\\])?)*");

        private static final class Step {
            final String property; // null when indexing directly into root array
            final int arrayIndex;  // -1 when no array index on this step

            Step(String property, int arrayIndex) {
                this.property = property;
                this.arrayIndex = arrayIndex;
            }
        }

        final Field field;
        final String[] paths;
        final Step[][] fastPaths;
        final com.jayway.jsonpath.JsonPath[] compiledPaths;

        Binding(Field field, String[] paths) {
            this.field = field;
            this.paths = paths;
            this.fastPaths = new Step[paths.length][];
            this.compiledPaths = new com.jayway.jsonpath.JsonPath[paths.length];
            for (int i = 0; i < paths.length; i++) {
                Step[] parsed = tryParseSimplePath(paths[i]);
                if (parsed != null) {
                    fastPaths[i] = parsed;
                } else {
                    compiledPaths[i] = com.jayway.jsonpath.JsonPath.compile(paths[i]);
                }
            }
        }

        static Step[] tryParseSimplePath(String path) {
            if (path == null || !SIMPLE_PATH.matcher(path).matches()) {
                return null;
            }
            List<Step> steps = new ArrayList<>(4);
            int len = path.length();
            int pos = 1; // skip '$'
            while (pos < len) {
                char c = path.charAt(pos);
                String prop = null;
                int arrIdx = -1;
                if (c == '.') {
                    pos++;
                    int start = pos;
                    while (pos < len) {
                        char ch = path.charAt(pos);
                        if (ch == '.' || ch == '[') {
                            break;
                        }
                        pos++;
                    }
                    prop = path.substring(start, pos);
                }
                if (pos < len && path.charAt(pos) == '[') {
                    pos++;
                    int start = pos;
                    while (pos < len && path.charAt(pos) != ']') {
                        pos++;
                    }
                    arrIdx = Integer.parseInt(path.substring(start, pos));
                    pos++; // skip ']'
                }
                steps.add(new Step(prop, arrIdx));
            }
            return steps.toArray(new Step[0]);
        }

        private static Object walkGson(Object root, Step[] steps) {
            Object cur = root;
            for (int i = 0; i < steps.length; i++) {
                Step s = steps[i];
                if (s.property != null) {
                    if (!(cur instanceof JsonObject)) {
                        return null;
                    }
                    cur = ((JsonObject) cur).get(s.property);
                    if (cur == null || ((cur instanceof JsonElement) && ((JsonElement) cur).isJsonNull())) {
                        return null;
                    }
                }
                if (s.arrayIndex >= 0) {
                    if (!(cur instanceof JsonArray)) {
                        return null;
                    }
                    JsonArray arr = (JsonArray) cur;
                    if (s.arrayIndex >= arr.size()) {
                        return null;
                    }
                    cur = arr.get(s.arrayIndex);
                    if (cur == null || ((cur instanceof JsonElement) && ((JsonElement) cur).isJsonNull())) {
                        return null;
                    }
                }
            }
            return cur;
        }

        Object read(DocumentContext parser) {
            boolean useFastGson = parser.configuration().jsonProvider().getClass() == GsonJsonProvider.class
                    && parser.configuration().getOptions().isEmpty()
                    && parser.configuration().getEvaluationListeners().isEmpty();

            for (int i = 0; i < paths.length; i++) {
                Step[] fast = fastPaths[i];
                if (useFastGson && fast != null) {
                    Object val = walkGson(parser.json(), fast);
                    if (val != null) {
                        return val;
                    }
                    continue;
                }
                try {
                    com.jayway.jsonpath.JsonPath compiled = compiledPaths[i];
                    Object val = compiled != null ? parser.read(compiled) : parser.read(paths[i]);
                    if (val != null && !((val instanceof JsonElement) && ((JsonElement) val).isJsonNull())) {
                        return val;
                    }
                } catch (PathNotFoundException e) {
                    Log.d(TAG, field.getDeclaringClass().getSimpleName() + ": Path not found: " + paths[i]);
                }
            }
            return null;
        }
    }

    private boolean processField(Binding binding, Object obj, DocumentContext parser) {
        Field field = binding.field;
        Object jsonVal = binding.read(parser);
        boolean done = false;
        if (jsonVal == null) {
            return false;
        }

        try {
            if (JsonPathObj.class.isAssignableFrom(field.getType())) {
                Object val = readType(field.getType(), jsonVal);
                field.set(obj, val);
            } else if (jsonVal instanceof JsonArray) {
                List<Object> list = null;
                Class<?> myType = ReflectionHelper.getGenericParamType(field);

                if (myType == null) {
                    Log.e(TAG, "Please, supply generic field for the list type: " + field);
                    return false;
                }

                for (Object jsonObj : (JsonArray) jsonVal) {
                    Object item;

                    if (jsonObj instanceof JsonPrimitive) {
                        item = parsePrimitive((JsonPrimitive) jsonObj);
                    } else {
                        item = readType(myType, jsonObj);
                    }

                    if (item != null) {
                        if (list == null) {
                            list = new ArrayList<>();
                        }

                        list.add(item);
                    }
                }

                field.set(obj, list);
            } else if (jsonVal instanceof JsonPrimitive) {
                Object val = parsePrimitive((JsonPrimitive) jsonVal);

                field.set(obj, val);
            } else if (jsonVal instanceof JsonObject) {
                Object val = readType(field.getType(), jsonVal);
                field.set(obj, val);
            }

            done = field.get(obj) != null; // field is set
        } catch (IllegalArgumentException e) {
            Log.d(TAG, "%s: Incompatible json value found %s. Same path on different types?", field.getType().getSimpleName(), jsonVal);
        } catch (IllegalAccessException e) {
            Log.d(TAG, "%s: Illegal access with value %s.", field.getType().getSimpleName(), jsonVal);
        }

        return done;
    }

    private String[] getJsonPath(Class<?> type) {
        JsonPath annotation = type.getAnnotation(JsonPath.class);
        return annotation != null ? annotation.value() : null;
    }

    private Object parsePrimitive(JsonPrimitive jsonVal) {
        Object val;

        if (jsonVal.isNumber()) {
            String numStr = jsonVal.toString();
            if (numStr.indexOf('.') >= 0 || numStr.indexOf('e') >= 0 || numStr.indexOf('E') >= 0) {
                val = jsonVal.getAsFloat(); // Float
            } else {
                val = jsonVal.getAsInt(); // Integer
            }
        } else if (jsonVal.isBoolean()) {
            val = jsonVal.getAsBoolean(); // Boolean
        } else {
            val = jsonVal.getAsString(); // String
        }

        return val;
    }

    public static final class FastGsonProbe {
        @JsonPath({"$.missing[0].text", "$.runs[1].text"})
        public String label;
        @JsonPath("$.level")
        public float level;
        @JsonPath({"$.nullField", "$.fallback"})
        public String fallbackVal;
        @JsonPath("$.nested.values[0]")
        public int firstValue;
    }

    /** Self-contained test hook runnable from downstream modules without Jayway on compile classpath. */
    public static boolean verifyFastGsonAndSkipForTesting() {
        com.jayway.jsonpath.Configuration conf = com.jayway.jsonpath.Configuration.builder()
                .jsonProvider(new GsonJsonProvider())
                .mappingProvider(new com.jayway.jsonpath.spi.mapper.GsonMappingProvider())
                .build();
        JsonPathTypeAdapter<FastGsonProbe> adapter = new JsonPathTypeAdapter<>(
                com.jayway.jsonpath.JsonPath.using(conf), FastGsonProbe.class);
        String json = "{\"runs\":[{\"text\":\"first\"},{\"text\":\"second\"}],\"level\":1e-1,"
                + "\"nullField\":null,\"fallback\":\"ok\",\"nested\":{\"values\":[42,99]}}";
        FastGsonProbe m = adapter.read(new java.io.ByteArrayInputStream(
                json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        if (m == null || !"second".equals(m.label) || Math.abs(m.level - 0.1f) > 0.0001f
                || !"ok".equals(m.fallbackVal) || m.firstValue != 42) {
            return false;
        }
        JsonPathSkipTypeAdapter<FastGsonProbe> skip = new JsonPathSkipTypeAdapter<>(
                com.jayway.jsonpath.JsonPath.using(conf), FastGsonProbe.class);
        String xssi = ")]}'\n" + json;
        FastGsonProbe s = skip.read(new java.io.ByteArrayInputStream(
                xssi.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return s != null && "second".equals(s.label) && s.firstValue == 42;
    }
}
