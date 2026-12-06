package os.aios.agent;

/** Scope of a user-requested system-page handoff. Never selects another display's tasks. */
final class SystemPageHandoff {
    static boolean canMove(int ownedDisplay, int taskDisplay, String target, String base,
            String top, boolean installation, String systemPackage) {
        if (ownedDisplay <= 0 || taskDisplay != ownedDisplay || target.isEmpty()) return false;
        return target.equals(base) || (installation && !systemPackage.isEmpty()
                && systemPackage.equals(base) && systemPackage.equals(top));
    }

    static boolean canReturn(boolean installation, boolean pageSeen, boolean pagePresent) {
        return !pagePresent && (!installation || pageSeen);
    }
}
