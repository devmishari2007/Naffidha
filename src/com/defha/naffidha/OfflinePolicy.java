package com.defha.naffidha;

/**
 * Pure routing decision for unknown commands. The default mode is
 * fully offline: an unknown command is taught/examples, never sent
 * anywhere. Cloud paths exist only behind an explicit mode choice.
 * No Android imports; host JVM tested.
 */
public final class OfflinePolicy {
    private OfflinePolicy() {}

    public enum Route { LOCAL, TEACH, PLANNER, VISUAL }

    /**
     * @param mode      stored mode string ("local"/"smart"/"visual")
     * @param known     the local parser understood the command
     * @param hasKey    a usable key exists for the cloud path
     */
    public static Route decide(String mode, boolean known, boolean hasKey) {
        if (known) return Route.LOCAL;
        if ("visual".equals(mode)) return hasKey ? Route.VISUAL : Route.TEACH;
        if ("smart".equals(mode)) return hasKey ? Route.PLANNER : Route.TEACH;
        // "local" and anything unrecognised: fully offline, no network.
        return Route.TEACH;
    }

    /** True when this mode may touch the network at all. */
    public static boolean mayUseNetwork(String mode) {
        return "smart".equals(mode) || "visual".equals(mode);
    }
}
