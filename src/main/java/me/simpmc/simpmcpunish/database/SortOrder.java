package me.simpmc.simpmcpunish.database;

/**
 * Whitelisted sort orders for the {@code /banlist} page query.
 *
 * <p>The SQL fragment is chosen from this enum and never built from user input,
 * so a sort token can never be injected into the statement.</p>
 */
public enum SortOrder {
    /** Newest punishment first ({@code created_at DESC, id DESC}). */
    NEWEST_FIRST("created_at DESC, id DESC", "page.created_at DESC, page.id DESC"),
    /** Oldest punishment first ({@code created_at ASC, id ASC}). */
    OLDEST_FIRST("created_at ASC, id ASC", "page.created_at ASC, page.id ASC");

    private final String orderBy;
    private final String pageOrderBy;

    SortOrder(String orderBy, String pageOrderBy) {
        this.orderBy = orderBy;
        this.pageOrderBy = pageOrderBy;
    }

    /** ORDER BY fragment for the paged sub-query. */
    public String orderBy() {
        return this.orderBy;
    }

    /** ORDER BY fragment for the outer query (uses the {@code page} alias). */
    public String pageOrderBy() {
        return this.pageOrderBy;
    }
}