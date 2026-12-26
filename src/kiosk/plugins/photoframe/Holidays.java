// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;

/** The holiday a photo was taken on, worked out from its date alone: American, Christian and Jewish ones. */
final class Holidays {
    /** Old photos known only by their year are often filed under January 1. */
    private static final int NEW_YEAR_FROM = 2005;

    private Holidays() {}

    /** The holiday's name, or empty. day counts from 1970. */
    static String on(long day) {
        Calendar date = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        date.setTimeInMillis(day * 86_400_000L);
        int year = date.get(Calendar.YEAR), month = date.get(Calendar.MONTH) + 1, of = date.get(Calendar.DAY_OF_MONTH);
        // 1970 began on a Thursday. Sunday is 0. week is 1 for the month's first such weekday.
        int weekday = (int) Math.floorMod(day + 4, 7L), week = (of + 6) / 7;
        switch (month * 100 + of) {
            case 101: if (year >= NEW_YEAR_FROM) return "New Year's Day"; break;
            case 214: return "Valentine's Day";
            case 704: return "Fourth of July";
            case 1031: return "Halloween";
            case 1224: return "Christmas Eve";
            case 1225: return "Christmas Day";
            case 1231: return "New Year's Eve";
            default:
        }
        if (month == 11 && weekday == 4 && week == 4) return "Thanksgiving";
        if (month == 5 && weekday == 0 && week == 2) return "Mother's Day";
        if (month == 6 && weekday == 0 && week == 3) return "Father's Day";
        if (month <= 4 && day == easter(year)) return "Easter";
        // Jewish holidays begin the evening before, so that day counts too.
        long newYear = roshHashanah(year + 3761);
        if (day >= newYear - 1 && day <= newYear + 1) return "Rosh Hashanah";
        if (day == newYear + 8 || day == newYear + 9) return "Yom Kippur";
        long passover = newYear - 163;
        if (day == passover - 1 || day == passover) return "Passover";
        // Kislev 25, after Tishri's 30 days and Cheshvan's 29, or 30 in the longest years.
        long hanukkah = newYear + 30 + ((roshHashanah(year + 3762) - newYear) % 10 == 5 ? 30 : 29) + 24;
        if (day >= hanukkah - 1 && day <= hanukkah + 7) return "Hanukkah";
        return "";
    }

    /** The first day of a Hebrew year, counted from 1970, by the fixed arithmetic calendar. */
    static long roshHashanah(int year) {
        long before = elapsed(year - 1), start = elapsed(year), after = elapsed(year + 1);
        int delay = after - start == 356 ? 2 : start - before == 382 ? 1 : 0;
        return start + delay - 2_092_590L;
    }

    /** Days from the calendar's beginning to the year's new moon, moved off the weekdays it may not fall on. */
    private static long elapsed(int year) {
        long months = Math.floorDiv(235L * year - 234, 19L), parts = 12_084 + 13_753 * months;
        long day = months * 29 + Math.floorDiv(parts, 25_920L);
        return Math.floorMod(3 * (day + 1), 7L) < 3 ? day + 1 : day;
    }

    private static long easter(int year) {
        int a = year % 19, b = year / 100, c = year % 100;
        int h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30;
        int l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7, m = (a + 11 * h + 22 * l) / 451;
        int n = h + l - 7 * m + 114;
        Calendar date = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        date.clear();
        date.set(year, n / 31 - 1, n % 31 + 1);
        return Math.floorDiv(date.getTimeInMillis(), 86_400_000L);
    }
}
