package com.tabletap.catalog.internal.menu;

import java.util.ArrayList;
import java.util.List;

/**
 * A small RFC 4180 CSV parser (standard Java only): comma-separated fields; a field may be quoted with
 * {@code "}, and then may contain commas, line breaks and doubled quotes ({@code ""} for one quote). Records
 * end with LF or CRLF; a final line break is optional. A UTF-8 byte order mark at the start is ignored.
 * <p>
 * Records are numbered from 1 (the header) in the order they appear, which is the row number a spreadsheet
 * shows. Parsing stops after {@code maxRecords} records, so an oversized file costs no more than that.
 */
final class CsvParser {

    /** One record: its number (1 = header) and its fields, unmodified (not trimmed). */
    record Record(int number, List<String> fields) {

        boolean blank() {
            return fields.stream().allMatch(String::isBlank);
        }
    }

    /** The text is not valid CSV: a quote in the middle of an unquoted field, or a quoted field never closed. */
    static final class MalformedCsvException extends Exception {

        private final int record;

        MalformedCsvException(int record, String message) {
            super(message);
            this.record = record;
        }

        int record() {
            return record;
        }
    }

    /** @param records the records read; {@code truncated} if there were more than {@code maxRecords} */
    record Result(List<Record> records, boolean truncated) {
    }

    private CsvParser() {
    }

    static Result parse(String text, int maxRecords) throws MalformedCsvException {
        String csv = text.startsWith("\uFEFF") ? text.substring(1) : text;
        List<Record> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        int number = 1;
        int i = 0;
        int length = csv.length();
        boolean fieldStarted = false; // something (even "") was read for the current record
        while (i < length) {
            char c = csv.charAt(i);
            if (c == '"' && field.isEmpty()) {
                // Quoted field: read to the closing quote; "" inside is one quote.
                i++;
                boolean closed = false;
                while (i < length) {
                    char q = csv.charAt(i);
                    if (q == '"') {
                        if (i + 1 < length && csv.charAt(i + 1) == '"') {
                            field.append('"');
                            i += 2;
                            continue;
                        }
                        closed = true;
                        i++;
                        break;
                    }
                    field.append(q);
                    i++;
                }
                if (!closed) {
                    throw new MalformedCsvException(number, "A quoted field is never closed");
                }
                fieldStarted = true;
                if (i < length && csv.charAt(i) != ',' && csv.charAt(i) != '\n' && csv.charAt(i) != '\r') {
                    throw new MalformedCsvException(number, "Unexpected text after a closing quote");
                }
                continue;
            }
            if (c == '"') {
                throw new MalformedCsvException(number,
                        "A quote inside an unquoted field; put the whole field in quotes and double the quote");
            }
            if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
                fieldStarted = true;
                i++;
                continue;
            }
            if (c == '\r' || c == '\n') {
                fields.add(field.toString());
                field.setLength(0);
                records.add(new Record(number, List.copyOf(fields)));
                fields.clear();
                fieldStarted = false;
                number++;
                i += c == '\r' && i + 1 < length && csv.charAt(i + 1) == '\n' ? 2 : 1;
                if (records.size() > maxRecords) {
                    return new Result(List.copyOf(records.subList(0, maxRecords)), true);
                }
                continue;
            }
            field.append(c);
            fieldStarted = true;
            i++;
        }
        if (fieldStarted || !field.isEmpty() || !fields.isEmpty()) {
            fields.add(field.toString());
            records.add(new Record(number, List.copyOf(fields)));
        }
        if (records.size() > maxRecords) {
            return new Result(List.copyOf(records.subList(0, maxRecords)), true);
        }
        return new Result(List.copyOf(records), false);
    }
}
