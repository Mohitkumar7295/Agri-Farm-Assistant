-- V3: AI Conversation History & Messages Schema (Supabase PostgreSQL 16)

CREATE TABLE IF NOT EXISTS ai_conversation_histories (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    farm_id UUID REFERENCES farms(id) ON DELETE SET NULL,
    pond_id UUID,
    shed_id UUID,
    domain VARCHAR(50) NOT NULL DEFAULT 'GENERAL',
    title VARCHAR(255),
    language VARCHAR(10) NOT NULL DEFAULT 'en',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ai_conv_user_updated
    ON ai_conversation_histories (user_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS ai_messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    conversation_id UUID NOT NULL REFERENCES ai_conversation_histories(id) ON DELETE CASCADE,
    role VARCHAR(30) NOT NULL,
    content TEXT NOT NULL,
    agent_name VARCHAR(100),
    protocol_citation VARCHAR(500),
    verified BOOLEAN NOT NULL DEFAULT TRUE,
    verification_warnings TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ai_messages_conv_created
    ON ai_messages (conversation_id, created_at ASC);
