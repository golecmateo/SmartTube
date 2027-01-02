package app.magora.googlecommon.common.converters.jsonpath.typeadapter;

import com.jayway.jsonpath.ParseContext;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

public class JsonPathSkipTypeAdapter<T> extends JsonPathTypeAdapter<T> {
    public JsonPathSkipTypeAdapter(ParseContext parser, Class<?> type) {
        super(parser, type);
    }

    public JsonPathSkipTypeAdapter(ParseContext parser, Type type) {
        super(parser, type);
    }

    @Override
    protected InputStream process(InputStream is) {
        return skipFirstLine(is);
    }

    private InputStream skipFirstLine(InputStream is) {
        if (is == null) {
            return null;
        }
        try {
            int b;
            while ((b = is.read()) != -1) {
                if (b == '\n') {
                    break;
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return is;
    }
}
