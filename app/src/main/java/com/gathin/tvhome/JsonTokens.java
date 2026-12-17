package com.gathin.tvhome;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Strict JSON tokens for the fixed, shallow schema. Duplicate members are rejected. */
final class JsonTokens {
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
    private static final String HEX = "0123456789abcdefABCDEF";
    private final String text;
    private final Matcher numbers;
    private int at;

    JsonTokens(String text) {
        this.text = text;
        numbers = NUMBER.matcher(text);
    }

    private void skipSpace() {
        while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) at++;
    }

    boolean maybe(char value) {
        skipSpace();
        if (at == text.length() || text.charAt(at) != value) return false;
        at++;
        return true;
    }

    void take(char value) {
        require(maybe(value), "JSON structure");
    }

    boolean finished() {
        skipSpace();
        return at == text.length();
    }

    String field(Set<String> fields) {
        String field = string();
        require(fields.add(field), "duplicate JSON field");
        take(':');
        return field;
    }

    String number() {
        skipSpace();
        require(numbers.region(at, text.length()).lookingAt(), "JSON number");
        at = numbers.end();
        return numbers.group();
    }

    boolean bool() {
        skipSpace();
        if (text.startsWith("true", at)) {
            at += 4;
            return true;
        }
        require(text.startsWith("false", at), "JSON boolean");
        at += 5;
        return false;
    }

    String string() {
        take('"');
        StringBuilder value = new StringBuilder();
        while (at < text.length()) {
            char next = text.charAt(at++);
            if (next == '"') return value.toString();
            require(next >= 32, "JSON string");
            if (next == '\\') next = escape();
            value.append(next);
        }
        throw new IllegalArgumentException("unterminated JSON string");
    }

    private char escape() {
        require(at < text.length(), "JSON escape");
        char next = text.charAt(at++);
        switch (next) {
            case '"': case '\\': case '/': return next;
            case 'b': return '\b';
            case 'f': return '\f';
            case 'n': return '\n';
            case 'r': return '\r';
            case 't': return '\t';
            case 'u':
                require(text.length() - at >= 4, "JSON Unicode escape");
                int point = 0;
                for (int i = 0; i < 4; i++) {
                    int digit = HEX.indexOf(text.charAt(at++));
                    require(digit >= 0, "JSON Unicode escape");
                    point = point * 16 + (digit >= 16 ? digit - 6 : digit);
                }
                return (char) point;
            default: throw new IllegalArgumentException("JSON escape");
        }
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    /** Validate duplicate keys, nesting and scalar lengths before the platform JSON parser. */
    void validateDocument() {
        value(0);
        require(finished(),"trailing JSON");
    }

    private void value(int depth) {
        require(depth <= 10, "JSON depth");
        if (maybe('{')) {
            Set<String> keys=new java.util.HashSet<>();
            if (!maybe('}')) {
                do {
                    require(keys.size()<1024 && field(keys).length()<=128, "JSON key");
                    value(depth+1);
                } while (maybe(','));
                take('}');
            }
        } else if (maybe('[')) {
            int count=0;
            if (!maybe(']')) {
                do { require(++count<=1024,"JSON array"); value(depth+1); } while (maybe(','));
                take(']');
            }
        } else {
            require(at<text.length(), "missing JSON value");
            char c=text.charAt(at);
            if (c=='"') require(string().length()<=4096,"JSON text");
            else if (c=='t' || c=='f') bool();
            else if (text.startsWith("null",at)) at+=4;
            else require(number().length()<=32,"JSON number");
        }
    }
}
