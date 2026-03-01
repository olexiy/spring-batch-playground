-- Schemas
CREATE SCHEMA IF NOT EXISTS behavior_assessment;
CREATE SCHEMA IF NOT EXISTS batch_metadata;

-- Source table (public schema is the default)
CREATE TABLE customer (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_number VARCHAR(20)  NOT NULL,
    first_name      VARCHAR(50)  NOT NULL,
    last_name       VARCHAR(50)  NOT NULL,
    date_of_birth   DATE,
    age             SMALLINT     NOT NULL,
    email           VARCHAR(100) NOT NULL,
    phone           VARCHAR(20),
    street          VARCHAR(100),
    city            VARCHAR(50),
    postal_code     VARCHAR(10),
    country_code    CHAR(2)      NOT NULL DEFAULT 'DE',
    reliability     SMALLINT,
    created_at      TIMESTAMP    NOT NULL DEFAULT now()
);

-- 5 test rows (date_of_birth nullable — covers edge-case in RowMapper)
INSERT INTO customer (customer_number, first_name, last_name, date_of_birth, age, email, country_code)
VALUES
    ('CUST-001', 'Alice', 'Schmidt', '2000-03-15', 25, 'alice@test.com', 'DE'),
    ('CUST-002', 'Bob',   'Mueller', '1985-07-22', 39, 'bob@test.com',   'DE'),
    ('CUST-003', 'Carol', 'Wagner',  '1970-11-30', 54, 'carol@test.com', 'AT'),
    ('CUST-004', 'Dave',  'Fischer', '1955-01-10', 70, 'dave@test.com',  'CH'),
    ('CUST-005', 'Eve',   'Becker',  '1995-06-01', 30, 'eve@test.com',   'DE');
