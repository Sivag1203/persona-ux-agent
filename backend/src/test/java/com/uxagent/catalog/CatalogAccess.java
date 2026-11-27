package com.uxagent.catalog;

/** Test access to package-private helpers. */
public final class CatalogAccess {

    private CatalogAccess() {
    }

    public static void validateJourney(JourneyDefinition j) {
        CatalogService.validateJourney(j, "test.yaml");
    }
}
