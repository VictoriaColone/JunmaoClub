package cn.normanclub.common;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import static cn.normanclub.common.ApiException.require;

/** Calendar days in the admin UI are inclusive. SQL compares millisecond timestamps in [from, until). */
public record ReportDateRange(Long fromInclusive, Long untilExclusive) {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final ReportDateRange ALL = new ReportDateRange(null, null);

    public static ReportDateRange parse(String startDate, String endDate) {
        LocalDate start = day(startDate), end = day(endDate);
        require(start == null || end == null || !start.isAfter(end), 400, "开始日期不能晚于结束日期");
        return new ReportDateRange(start == null ? null : midnight(start),
                                   end == null ? null : midnight(end.plusDays(1)));
    }

    private static LocalDate day(String value) {
        if (value == null || value.isBlank()) return null;
        require(value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"), 400, "日期格式须为 YYYY-MM-DD");
        try {
            LocalDate date = LocalDate.parse(value);
            require(date.getYear() > 0, 400, "日期无效");
            return date;
        } catch (DateTimeException invalid) {
            throw new ApiException(400, "日期无效");
        }
    }

    private static long midnight(LocalDate day) {
        return day.atStartOfDay(ZONE).toInstant().toEpochMilli();
    }
}
