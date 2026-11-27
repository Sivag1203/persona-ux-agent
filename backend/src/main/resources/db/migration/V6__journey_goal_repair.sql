-- Repair: JourneyDefinition.isGoal()/isExplore() were serialized as JSON properties, so the "goal" text was overwritten
-- with a boolean in stored journeys and run snapshots. Remove the corrupted properties (the goal text cannot be
-- recovered from the database). Shipped (SEED) rows are marked so CatalogService re-writes them from the YAML on start.
update journey
set definition = definition - 'goal' - 'explore',
    checksum   = case when source = 'SEED' then 'needs-reseed' else checksum end
where jsonb_typeof(definition -> 'goal') = 'boolean';

update run
set journey_snapshot = journey_snapshot - 'goal' - 'explore'
where jsonb_typeof(journey_snapshot -> 'goal') = 'boolean';
