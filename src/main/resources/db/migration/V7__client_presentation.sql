-- Maintained by the company's own users; registry detail replacements never touch these columns.
ALTER TABLE corporate.clients
    ADD COLUMN website varchar(255) CHECK (website ~* '^https?://[^[:space:]]+$'),
    ADD COLUMN description varchar(2000);
