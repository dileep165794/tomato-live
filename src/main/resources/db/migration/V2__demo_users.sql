-- Fixed accounts for reviewers. They can sign in only when DEMO_PASSWORD is set.
INSERT INTO users (id, role, name, lat, lng) VALUES
    ('00000000-0000-4000-8000-000000000001', 'CUSTOMER',   'demo-customer',   28.5390, 77.3950),
    ('00000000-0000-4000-8000-000000000002', 'RESTAURANT', 'demo-restaurant', 28.5355, 77.3910),
    ('00000000-0000-4000-8000-000000000003', 'RIDER',      'demo-rider',      28.5360, 77.3915);
