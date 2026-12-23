-- Fictional players in batting order. Positions 7–11 bowl in rotation.
INSERT INTO krikbuzz.teams VALUES ('India'), ('Australia');
INSERT INTO krikbuzz.players (id, team, position, name) VALUES
    (1, 'India', 1, 'Aarav Sen'), (2, 'India', 2, 'Kiran Dev'),
    (3, 'India', 3, 'Rohan Kale'), (4, 'India', 4, 'Samar Rao'),
    (5, 'India', 5, 'Nikhil Das'), (6, 'India', 6, 'Arun Pillai'),
    (7, 'India', 7, 'Ishan Roy'), (8, 'India', 8, 'Milan Shah'),
    (9, 'India', 9, 'Dev Batra'), (10, 'India', 10, 'Tejas Lal'),
    (11, 'India', 11, 'Yash Pal'),
    (12, 'Australia', 1, 'Evan Hart'), (13, 'Australia', 2, 'Liam Cross'),
    (14, 'Australia', 3, 'Noah Brooks'), (15, 'Australia', 4, 'Ben Foster'),
    (16, 'Australia', 5, 'Max West'), (17, 'Australia', 6, 'Theo Doyle'),
    (18, 'Australia', 7, 'Finn Walker'), (19, 'Australia', 8, 'Jack Hill'),
    (20, 'Australia', 9, 'Will Moss'), (21, 'Australia', 10, 'Sam Flint'),
    (22, 'Australia', 11, 'Cole Bell');

INSERT INTO krikbuzz.matches (id, home, away) VALUES ('demo', 'India', 'Australia');
INSERT INTO krikbuzz.delivery_dispatch (match_id) VALUES ('demo');
INSERT INTO krikbuzz.innings (match_id, cycle_id, number, batting_team, bowling_team)
VALUES ('demo', 1, 1, 'India', 'Australia');
INSERT INTO krikbuzz.overs (innings_id, number)
SELECT id, n FROM krikbuzz.innings CROSS JOIN generate_series(1, 20) n WHERE match_id = 'demo';
