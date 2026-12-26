-- A single active profile keeps document and query embedding spaces aligned.
-- Existing profiles are not changed. Migration fails safely if multiple
-- active profiles already exist.

CREATE UNIQUE INDEX uq_embedding_profiles_single_active
    ON public.embedding_profiles (active)
    WHERE active = TRUE;

-- Versioned local feature hashing. No external provider or API is used.
INSERT INTO public.embedding_profiles (
    provider,
    model,
    model_revision,
    dimensions,
    document_task_type,
    query_task_type,
    normalization,
    active
)
VALUES (
    'local',
    'signed-feature-hash',
    'v1',
    768,
    'LOCAL_FEATURE_HASH',
    'LOCAL_FEATURE_HASH',
    'L2',
    TRUE
);