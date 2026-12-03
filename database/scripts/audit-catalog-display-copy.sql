-- psql audit for the explicitly approved QA databases. Returns counts only.
\set ON_ERROR_STOP on
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '150s';

\pset format csv

SELECT format(
    'SELECT %L AS table_name, count(*) AS total_rows, count(*) FILTER (WHERE %s) AS candidate_rows FROM %I.%I;',
    table_name, string_agg(
        format('(%I::text ~* %L)', column_name,
            'đồ án|mô phỏng|dữ liệu (mẫu|thử nghiệm|giả lập)|academic|simulation|simulated|synthetic|demo data|mock data|sample data|test data|seed data|catalog_proposal|placeholder'),
        ' OR ' ORDER BY ordinal_position),
    table_schema, table_name)
FROM information_schema.columns
JOIN information_schema.tables USING (table_schema, table_name)
WHERE table_schema = 'public'
  AND table_type = 'BASE TABLE'
  AND (data_type IN ('text', 'character varying', 'character', 'json', 'jsonb')
       OR udt_name IN ('citext', '_text', '_varchar'))
GROUP BY table_schema, table_name
ORDER BY table_name
\gexec

\if :{?columns}
-- Optional per-column breakdown for triage of remaining candidates.
SELECT format(
    'SELECT %L AS table_name, %L AS column_name, count(*) AS candidate_rows FROM %I.%I WHERE %I::text ~* %L HAVING count(*) > 0;',
    table_name, column_name, table_schema, table_name, column_name,
    'đồ án|mô phỏng|dữ liệu (mẫu|thử nghiệm|giả lập)|academic|simulation|simulated|synthetic|demo data|mock data|sample data|test data|seed data|catalog_proposal|placeholder')
FROM information_schema.columns
JOIN information_schema.tables USING (table_schema, table_name)
WHERE table_schema='public' AND table_type='BASE TABLE'
  AND (data_type IN ('text', 'character varying', 'character', 'json', 'jsonb')
       OR udt_name IN ('citext', '_text', '_varchar'))
ORDER BY table_name, ordinal_position
\gexec
\endif
-- Pair completeness is measured by catalog kind and item, without exposing data values.
SELECT entity_kind, count(*) AS items,
       count(*) FILTER (WHERE vi AND en) AS both_locales,
       count(*) FILTER (WHERE vi_copy AND en_copy) AS both_descriptions
FROM (
    SELECT entity_kind, entity_code,
           bool_or(locale = 'vi') AS vi,
           bool_or(locale = 'en') AS en,
           bool_or(locale = 'vi' AND nullif(btrim(description), '') IS NOT NULL) AS vi_copy,
           bool_or(locale = 'en' AND nullif(btrim(description), '') IS NOT NULL) AS en_copy
    FROM public."CatalogTranslation"
    GROUP BY entity_kind, entity_code
) localized
GROUP BY entity_kind
ORDER BY entity_kind;

SELECT count(*) AS foreign_keys, count(*) FILTER (WHERE NOT convalidated) AS not_validated
FROM pg_constraint
WHERE contype='f' AND connamespace='public'::regnamespace;
-- Hash primary-key sets to check that content updates preserved row identity.
SELECT format(
    'SELECT %L AS key_table, count(*) AS key_rows, md5(coalesce(string_agg(key, %L ORDER BY key), %L)) AS key_fingerprint FROM (SELECT jsonb_build_array(%s)::text AS key FROM %I.%I) existing_keys;',
    relation.relname, E'\n', '', string_agg(format('%I', attr.attname), ', ' ORDER BY position.ordinality),
    namespace.nspname, relation.relname)
FROM pg_index idx
JOIN pg_class relation ON relation.oid=idx.indrelid
JOIN pg_namespace namespace ON namespace.oid=relation.relnamespace
CROSS JOIN LATERAL unnest(idx.indkey) WITH ORDINALITY AS position(attnum, ordinality)
JOIN pg_attribute attr ON attr.attrelid=relation.oid AND attr.attnum=position.attnum
WHERE idx.indisprimary AND namespace.nspname='public' AND relation.relname <> 'flyway_schema_history'
GROUP BY namespace.nspname, relation.relname
ORDER BY relation.relname
\gexec
\if :{?fingerprints}
-- Compare known catalog tables per row without exporting IDs or actual copy.
SELECT format(
    'SELECT %L AS copy_table, md5(jsonb_build_array(%s)::text) AS row_key, md5(to_jsonb(q)::text) AS row_fingerprint FROM %I.%I q ORDER BY row_key;',
    relation.relname,
    string_agg(format('q.%I', attr.attname), ', ' ORDER BY position.ordinality),
    namespace.nspname, relation.relname)
FROM pg_index idx
JOIN pg_class relation ON relation.oid=idx.indrelid
JOIN pg_namespace namespace ON namespace.oid=relation.relnamespace
CROSS JOIN LATERAL unnest(idx.indkey) WITH ORDINALITY AS position(attnum, ordinality)
JOIN pg_attribute attr ON attr.attrelid=relation.oid AND attr.attnum=position.attnum
WHERE idx.indisprimary AND namespace.nspname='public'
  AND relation.relname IN ('OnboardActivity','Service','ShoreExcursion','Supplier','TourPackage',
      'CatalogTranslation','Product','Port','Destination','CommercialPolicyCatalog','FarePackageTemplateVersion')
GROUP BY namespace.nspname, relation.relname
ORDER BY relation.relname
\gexec
\endif
ROLLBACK;
