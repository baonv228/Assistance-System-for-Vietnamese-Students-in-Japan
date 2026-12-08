-- Duplicate keywords ignore case, while accents remain meaningful (GBR-19). The Admin service separately normalizes
-- spaces and punctuation before checking, so the database enforces the same case/accent distinction on every write.
ALTER TABLE banned_keywords
  MODIFY keyword VARCHAR(100)
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_as_ci
    NOT NULL;
