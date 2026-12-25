package com.sep490.vsa.feature.work.payroll;

import java.util.List;
import java.util.Optional;

/**
 * Every withholding table the application knows, by tax year. Loaded once at start from the classpath index
 * {@code work/tax/index.json} ({@code {"files": ["withholding-2026.json", …]}}); a file that breaks a rule of contract
 * §5.3 stops the start (IllegalStateException naming the file and the rule). Never another year's table for a year that
 * has none (BR-TAX-14). Public signatures are FINAL (contract §3.3); the reading and the checks live in
 * {@link WithholdingTableParser}.
 */
public final class WithholdingTables {

    private final List<WithholdingTable> tables;

    private WithholdingTables(List<WithholdingTable> tables) {
        this.tables = List.copyOf(tables);
    }

    /** The tables listed in {@code work/tax/index.json} on the classpath, checked (contract §5.3). */
    public static WithholdingTables fromClasspath() {
        return fromClasspath(WithholdingTableParser.CLASSPATH_DIR);
    }

    /**
     * The tables listed in {@code <directory>/index.json} on the classpath (tests: fixture folders). The index must
     * list at least one file; a listed file that is missing or breaks a rule, or two files of one taxYear, →
     * IllegalStateException naming the file and the rule.
     */
    static WithholdingTables fromClasspath(String directory) {
        return of(WithholdingTableParser.readIndex(directory));
    }

    /** One table parsed from its JSON text and checked (contract §5.3); {@code name} only names it in errors. */
    public static WithholdingTable parse(String name, String json) {
        return WithholdingTableParser.parse(name, json);
    }

    /** These tables (tests); two tables of one year → IllegalArgumentException. */
    public static WithholdingTables of(List<WithholdingTable> tables) {
        return new WithholdingTables(WithholdingTableParser.distinctYears(tables));
    }

    /** The table of the payments made in {@code taxYear}, else empty. */
    public Optional<WithholdingTable> forYear(int taxYear) {
        return tables.stream().filter(t -> t.taxYear() == taxYear).findFirst();
    }

    /** Every table, oldest year first. */
    public List<WithholdingTable> all() {
        return tables;
    }
}
