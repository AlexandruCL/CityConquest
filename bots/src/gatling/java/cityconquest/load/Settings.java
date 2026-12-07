package cityconquest.load;

/** Settings of a simulation: a system property ({@code -Dname=value}), else an environment variable, else a default. */
final class Settings {
    private Settings() {}

    static String text(String property, String env, String fallback) {
        String v = System.getProperty(property);
        if (v == null || v.isBlank()) v = System.getenv(env);
        return v == null || v.isBlank() ? fallback : v;
    }

    static int number(String property, String env, int fallback) {
        return Integer.parseInt(text(property, env, Integer.toString(fallback)));
    }
}
