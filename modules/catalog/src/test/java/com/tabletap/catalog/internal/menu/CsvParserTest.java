package com.tabletap.catalog.internal.menu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class CsvParserTest {

    private static List<CsvParser.Record> parse(String text) throws Exception {
        return CsvParser.parse(text, 100).records();
    }

    @Test
    void plainFieldsAndBothLineEndings() throws Exception {
        List<CsvParser.Record> records = parse("a,b,c\r\n1,2,3\n4,5,6");

        assertThat(records).extracting(CsvParser.Record::fields)
                .containsExactly(List.of("a", "b", "c"), List.of("1", "2", "3"), List.of("4", "5", "6"));
        assertThat(records).extracting(CsvParser.Record::number).containsExactly(1, 2, 3);
    }

    @Test
    void quotedFieldsMayHoldCommasQuotesAndLineBreaks() throws Exception {
        List<CsvParser.Record> records = parse("name,description\n\"Dal, tadka\",\"Slow-cooked \"\"yellow\"\" lentils\nwith ghee\"\nNext,row\n");

        assertThat(records.get(1).fields()).containsExactly("Dal, tadka", "Slow-cooked \"yellow\" lentils\nwith ghee");
        assertThat(records.get(2).number()).as("a line break inside quotes does not start a record").isEqualTo(3);
    }

    @Test
    void emptyFieldsAndAFinalLineBreakAreKept() throws Exception {
        List<CsvParser.Record> records = parse("a,b,c\n,,\n\"\",x,\n");

        assertThat(records).hasSize(3);
        assertThat(records.get(1).fields()).containsExactly("", "", "");
        assertThat(records.get(1).blank()).isTrue();
        assertThat(records.get(2).fields()).containsExactly("", "x", "");
    }

    @Test
    void aByteOrderMarkIsIgnored() throws Exception {
        assertThat(parse("\uFEFFsection,name\n").getFirst().fields()).containsExactly("section", "name");
    }

    @Test
    void malformedQuotingIsReportedWithItsRecord() {
        assertThatThrownBy(() -> parse("a,b\n1,\"never closed\n2,3\n"))
                .isInstanceOfSatisfying(CsvParser.MalformedCsvException.class, e -> assertThat(e.record()).isEqualTo(2));
        assertThatThrownBy(() -> parse("a,b\n1,2\n3,ab\"c\n"))
                .isInstanceOfSatisfying(CsvParser.MalformedCsvException.class, e -> assertThat(e.record()).isEqualTo(3));
        assertThatThrownBy(() -> parse("a,b\n\"x\"y,2\n"))
                .isInstanceOf(CsvParser.MalformedCsvException.class);
    }

    @Test
    void parsingStopsAfterTheRecordLimit() throws Exception {
        CsvParser.Result result = CsvParser.parse("h\n1\n2\n3\n4\n", 3);

        assertThat(result.truncated()).isTrue();
        assertThat(result.records()).hasSize(3);
        assertThat(CsvParser.parse("h\n1\n2\n", 3).truncated()).isFalse();
    }
}
