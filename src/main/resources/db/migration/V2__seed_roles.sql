-- Seed canonical TenderHaat authorization roles

INSERT INTO roles (name)
VALUES ('ADMIN'),
       ('BUYER'),
       ('SELLER')
ON CONFLICT (name) DO NOTHING;
