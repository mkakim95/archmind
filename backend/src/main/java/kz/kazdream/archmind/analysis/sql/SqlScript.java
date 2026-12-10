package kz.kazdream.archmind.analysis.sql;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a SQL file into statements. Comments and literal text are blanked out
 * in a parallel view of the same length, so a pattern match never reads a table
 * name out of a comment while line numbers still point at the original file.
 */
final class SqlScript {

    private SqlScript() {}

    record Statement(String text, String sourceText, int startLine, int endLine) {}

    record Item(String text, String sourceText) {}

    static List<Statement> statements(String content) {
        String scrubbed = scrub(content);
        List<Statement> statements = new ArrayList<>();
        int line = 1;
        int statementStartLine = 1;
        int start = 0;
        for (int index = 0; index < scrubbed.length(); index++) {
            char current = scrubbed.charAt(index);
            if (current == '\n') {
                line++;
                continue;
            }
            if (current != ';') {
                continue;
            }
            addStatement(
                    statements, scrubbed, content, start, index + 1, statementStartLine, line);
            start = index + 1;
            statementStartLine = line;
        }
        addStatement(
                statements,
                scrubbed,
                content,
                start,
                scrubbed.length(),
                statementStartLine,
                line);
        return statements;
    }

    private static void addStatement(
            List<Statement> statements,
            String scrubbed,
            String source,
            int start,
            int end,
            int startLine,
            int endLine) {
        String text = scrubbed.substring(start, end);
        if (text.isBlank()) {
            return;
        }
        int leadingBlankLines = leadingBlankLines(text);
        statements.add(new Statement(
                text,
                source.substring(start, end),
                startLine + leadingBlankLines,
                endLine));
    }

    private static int leadingBlankLines(String text) {
        int lines = 0;
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (current == '\n') {
                lines++;
            } else if (!Character.isWhitespace(current)) {
                break;
            }
        }
        return lines;
    }

    /**
     * Replaces comment and literal characters with spaces, keeping every other
     * character and all newlines at their original offset.
     */
    private static String scrub(String content) {
        char[] scrubbed = content.toCharArray();
        int index = 0;
        while (index < scrubbed.length) {
            char current = scrubbed[index];
            if (current == '-' && next(scrubbed, index) == '-') {
                index = blankUntil(scrubbed, index, "\n", false);
            } else if (current == '/' && next(scrubbed, index) == '*') {
                index = blankUntil(scrubbed, index + 2, "*/", true);
            } else if (current == '\'') {
                index = blankQuoted(scrubbed, index, current);
            } else if (current == '"' || current == '`') {
                index = skipQuoted(scrubbed, index, current);
            } else if (current == '$') {
                index = blankDollarQuoted(scrubbed, index);
            } else {
                index++;
            }
        }
        return new String(scrubbed);
    }

    private static int blankUntil(char[] scrubbed, int from, String terminator, boolean blankTerminator) {
        int index = from;
        while (index < scrubbed.length) {
            if (matches(scrubbed, index, terminator)) {
                if (!blankTerminator) {
                    return index;
                }
                blank(scrubbed, index, index + terminator.length());
                return index + terminator.length();
            }
            blank(scrubbed, index, index + 1);
            index++;
        }
        return index;
    }

    private static int blankQuoted(char[] scrubbed, int from, char quote) {
        int index = from + 1;
        while (index < scrubbed.length) {
            if (scrubbed[index] == quote) {
                if (index + 1 < scrubbed.length && scrubbed[index + 1] == quote) {
                    blank(scrubbed, index, index + 2);
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            blank(scrubbed, index, index + 1);
            index++;
        }
        return index;
    }

    /** Quoted identifiers keep their text — only their delimiters are stepped over. */
    private static int skipQuoted(char[] scrubbed, int from, char quote) {
        int index = from + 1;
        while (index < scrubbed.length) {
            if (scrubbed[index] == quote) {
                if (index + 1 < scrubbed.length && scrubbed[index + 1] == quote) {
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            index++;
        }
        return index;
    }

    /** Handles PostgreSQL bodies such as {@code $$ ... $$} and {@code $tag$ ... $tag$}. */
    private static int blankDollarQuoted(char[] scrubbed, int from) {
        int closingTag = from + 1;
        while (closingTag < scrubbed.length
                && (Character.isLetterOrDigit(scrubbed[closingTag]) || scrubbed[closingTag] == '_')) {
            closingTag++;
        }
        if (closingTag >= scrubbed.length || scrubbed[closingTag] != '$') {
            return from + 1;
        }
        String tag = new String(scrubbed, from, closingTag - from + 1);
        int index = closingTag + 1;
        while (index < scrubbed.length) {
            if (matches(scrubbed, index, tag)) {
                blank(scrubbed, index, index + tag.length());
                return index + tag.length();
            }
            blank(scrubbed, index, index + 1);
            index++;
        }
        return index;
    }

    private static boolean matches(char[] scrubbed, int index, String candidate) {
        if (index + candidate.length() > scrubbed.length) {
            return false;
        }
        for (int offset = 0; offset < candidate.length(); offset++) {
            if (scrubbed[index + offset] != candidate.charAt(offset)) {
                return false;
            }
        }
        return true;
    }

    private static void blank(char[] scrubbed, int from, int to) {
        for (int index = from; index < Math.min(to, scrubbed.length); index++) {
            if (scrubbed[index] != '\n') {
                scrubbed[index] = ' ';
            }
        }
    }

    private static char next(char[] scrubbed, int index) {
        return index + 1 < scrubbed.length ? scrubbed[index + 1] : '\0';
    }

    /** Splits a parenthesised body on commas that are not nested. */
    static List<String> topLevelItems(String body) {
        return topLevelItems(body, body).stream().map(Item::text).toList();
    }

    /**
     * Splits a scrubbed body and the exact source body at the same offsets. The
     * scrubbed text is safe to inspect while sourceText preserves database type
     * spelling and the original DDL fragment.
     */
    static List<Item> topLevelItems(String body, String sourceBody) {
        if (body.length() != sourceBody.length()) {
            throw new IllegalArgumentException("scrubbed and source SQL must have equal length");
        }
        List<Item> items = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int index = 0; index < body.length(); index++) {
            char current = body.charAt(index);
            if (current == '(') {
                depth++;
            } else if (current == ')') {
                depth--;
            } else if (current == ',' && depth == 0) {
                items.add(new Item(
                        body.substring(start, index),
                        sourceBody.substring(start, index)));
                start = index + 1;
            }
        }
        items.add(new Item(body.substring(start), sourceBody.substring(start)));
        return items.stream().filter(item -> !item.text().isBlank()).toList();
    }

    /** Body of the parenthesised group that opens at {@code open}, or null when unbalanced. */
    static String parenthesizedBody(String text, int open) {
        int depth = 0;
        for (int index = open; index < text.length(); index++) {
            char current = text.charAt(index);
            if (current == '(') {
                depth++;
            } else if (current == ')') {
                depth--;
                if (depth == 0) {
                    return text.substring(open + 1, index);
                }
            }
        }
        return null;
    }

    static int lineOf(String text, int offset, int firstLine) {
        int line = firstLine;
        for (int index = 0; index < Math.min(offset, text.length()); index++) {
            if (text.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }
}
