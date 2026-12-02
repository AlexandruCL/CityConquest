package cityconquest.agent;

import java.util.List;

/** The model's reply for one cluster (section 1, "Model reply"). */
public record Diagnosis(String pattern, Verdict verdict, String action, String level, List<String> evidenceIds,
                        List<String> needMovementFor, String rationale) {

    public enum Verdict { LIKELY_CHEATING, LIKELY_FALSE_POSITIVE, UNCLEAR }
}
