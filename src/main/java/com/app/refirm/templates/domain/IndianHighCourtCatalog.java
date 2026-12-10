package com.app.refirm.templates.domain;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Authoritative catalog of all 25 High Courts of India with Principal Seats,
 * permanent Benches, territorial jurisdiction, and original civil pecuniary thresholds.
 */
public final class IndianHighCourtCatalog {

    public record HighCourtInfo(
            String id,
            String officialName,
            String principalSeat,
            List<String> permanentBenches,
            List<String> statesAndUts,
            Long originalCivilFloorRupees,
            List<String> matchAliases
    ) {}

    public static final List<HighCourtInfo> ALL_HIGH_COURTS = List.of(
            new HighCourtInfo("ALLAHABAD", "High Court of Judicature at Allahabad", "Prayagraj (Allahabad)",
                    List.of("Lucknow Bench"), List.of("Uttar Pradesh"), null,
                    List.of("allahabad", "prayagraj")),
            new HighCourtInfo("ANDHRA_PRADESH", "High Court of Andhra Pradesh", "Amaravati",
                    List.of(), List.of("Andhra Pradesh"), null,
                    List.of("andhra pradesh", "amaravati")),
            new HighCourtInfo("BOMBAY", "High Court of Judicature at Bombay", "Mumbai",
                    List.of("Nagpur Bench", "Aurangabad Bench", "Goa Bench (Panaji)"),
                    List.of("Maharashtra", "Goa", "Dadra and Nagar Haveli and Daman and Diu"),
                    100_000_000L, List.of("bombay", "mumbai")),
            new HighCourtInfo("CALCUTTA", "High Court at Calcutta", "Kolkata",
                    List.of("Jalpaiguri Circuit Bench", "Port Blair Circuit Bench"),
                    List.of("West Bengal", "Andaman and Nicobar Islands"),
                    1_000_000L, List.of("calcutta", "kolkata")),
            new HighCourtInfo("CHHATTISGARH", "High Court of Chhattisgarh", "Bilaspur",
                    List.of(), List.of("Chhattisgarh"), null,
                    List.of("chhattisgarh", "bilaspur")),
            new HighCourtInfo("DELHI", "High Court of Delhi", "New Delhi",
                    List.of(), List.of("Delhi", "NCT of Delhi"),
                    20_000_000L, List.of("delhi high court", "high court of delhi")),
            new HighCourtInfo("GAUHATI", "Gauhati High Court", "Guwahati",
                    List.of("Kohima Bench", "Aizawl Bench", "Itanagar Bench"),
                    List.of("Assam", "Nagaland", "Mizoram", "Arunachal Pradesh"),
                    null, List.of("gauhati", "guwahati")),
            new HighCourtInfo("GUJARAT", "High Court of Gujarat", "Ahmedabad",
                    List.of(), List.of("Gujarat"), null,
                    List.of("gujarat", "ahmedabad")),
            new HighCourtInfo("HIMACHAL_PRADESH", "High Court of Himachal Pradesh", "Shimla",
                    List.of(), List.of("Himachal Pradesh"),
                    10_000_000L, List.of("himachal pradesh", "shimla")),
            new HighCourtInfo("JK_LADAKH", "High Court of Jammu & Kashmir and Ladakh", "Srinagar / Jammu",
                    List.of(), List.of("Jammu and Kashmir", "Ladakh"), null,
                    List.of("jammu", "kashmir", "ladakh")),
            new HighCourtInfo("JHARKHAND", "High Court of Jharkhand", "Ranchi",
                    List.of(), List.of("Jharkhand"), null,
                    List.of("jharkhand", "ranchi")),
            new HighCourtInfo("KARNATAKA", "High Court of Karnataka", "Bengaluru",
                    List.of("Dharwad Bench", "Kalaburagi Bench"), List.of("Karnataka"), null,
                    List.of("karnataka", "bengaluru", "bangalore")),
            new HighCourtInfo("KERALA", "High Court of Kerala", "Ernakulam (Kochi)",
                    List.of(), List.of("Kerala", "Lakshadweep"), null,
                    List.of("kerala", "ernakulam", "kochi")),
            new HighCourtInfo("MADHYA_PRADESH", "High Court of Madhya Pradesh", "Jabalpur",
                    List.of("Indore Bench", "Gwalior Bench"), List.of("Madhya Pradesh"), null,
                    List.of("madhya pradesh", "jabalpur")),
            new HighCourtInfo("MADRAS", "High Court of Judicature at Madras", "Chennai",
                    List.of("Madurai Bench"), List.of("Tamil Nadu", "Puducherry"),
                    10_000_000L, List.of("madras", "chennai")),
            new HighCourtInfo("MANIPUR", "High Court of Manipur", "Imphal",
                    List.of(), List.of("Manipur"), null,
                    List.of("manipur", "imphal")),
            new HighCourtInfo("MEGHALAYA", "High Court of Meghalaya", "Shillong",
                    List.of(), List.of("Meghalaya"), null,
                    List.of("meghalaya", "shillong")),
            new HighCourtInfo("ORISSA", "High Court of Orissa", "Cuttack",
                    List.of(), List.of("Odisha"), null,
                    List.of("orissa", "odisha", "cuttack")),
            new HighCourtInfo("PATNA", "High Court of Judicature at Patna", "Patna",
                    List.of(), List.of("Bihar"), null,
                    List.of("patna", "bihar")),
            new HighCourtInfo("PUNJAB_AND_HARYANA", "High Court of Punjab and Haryana", "Chandigarh",
                    List.of(), List.of("Punjab", "Haryana", "Chandigarh"), null,
                    List.of("punjab and haryana", "chandigarh")),
            new HighCourtInfo("RAJASTHAN", "High Court of Judicature for Rajasthan", "Jodhpur",
                    List.of("Jaipur Bench"), List.of("Rajasthan"), null,
                    List.of("rajasthan", "jodhpur")),
            new HighCourtInfo("SIKKIM", "High Court of Sikkim", "Gangtok",
                    List.of(), List.of("Sikkim"), null,
                    List.of("sikkim", "gangtok")),
            new HighCourtInfo("TELANGANA", "High Court for the State of Telangana", "Hyderabad",
                    List.of(), List.of("Telangana"), null,
                    List.of("telangana", "hyderabad")),
            new HighCourtInfo("TRIPURA", "High Court of Tripura", "Agartala",
                    List.of(), List.of("Tripura"), null,
                    List.of("tripura", "agartala")),
            new HighCourtInfo("UTTARAKHAND", "High Court of Uttarakhand", "Nainital",
                    List.of(), List.of("Uttarakhand"), null,
                    List.of("uttarakhand", "nainital"))
    );

    private IndianHighCourtCatalog() {}

    public static Optional<HighCourtInfo> matchHighCourtByName(String courtName) {
        if (courtName == null || courtName.isBlank()) {
            return Optional.empty();
        }
        String lower = courtName.toLowerCase(Locale.ROOT).trim();
        if (!lower.contains("high court") && !lower.contains("judicature")) {
            return Optional.empty();
        }
        for (HighCourtInfo hc : ALL_HIGH_COURTS) {
            if (lower.contains(hc.officialName().toLowerCase(Locale.ROOT))) {
                return Optional.of(hc);
            }
            for (String alias : hc.matchAliases()) {
                if (lower.contains(alias)) {
                    return Optional.of(hc);
                }
            }
        }
        return Optional.empty();
    }
}
