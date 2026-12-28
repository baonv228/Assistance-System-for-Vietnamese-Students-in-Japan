package com.sep490.vsa.feature.work;

import com.sep490.vsa.feature.work.payroll.WithholdingTables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The withholding tables of "Bảng lương tháng" (contract §5), loaded once at start from the classpath
 * ({@code work/tax/index.json}). A file that breaks a rule of §5.3 stops the start (IllegalStateException naming it).
 */
@Configuration
public class WorkPayrollConfig {

    @Bean
    public WithholdingTables withholdingTables() {
        return WithholdingTables.fromClasspath();
    }
}
