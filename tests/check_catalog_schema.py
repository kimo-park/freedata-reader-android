"""SQLite schema and merge smoke test; exercises the CREATE/ALTER SQL in ChapterStore."""
from pathlib import Path
import re
import sqlite3

source = Path('app/src/main/java/com/freedata/reader/ChapterStore.kt').read_text()
sqls = re.findall(r'db\.execSQL\("([^"\\]+)"\)', source)
create = list(dict.fromkeys(x for x in sqls if x.startswith('CREATE TABLE pages ') or x.startswith('CREATE TABLE sources ') or x.startswith('CREATE TABLE catalog_') or x.startswith('CREATE INDEX catalog_') or x.startswith('CREATE TABLE source_checks ')))
alter = 'ALTER TABLE catalog_versions ADD COLUMN guessed INTEGER NOT NULL DEFAULT 0'
assert alter in sqls
partial = 'ALTER TABLE catalog_versions ADD COLUMN partial INTEGER NOT NULL DEFAULT 0'
progress = 'ALTER TABLE catalog_versions ADD COLUMN last_page INTEGER NOT NULL DEFAULT 0'
assert partial in sqls and progress in sqls
for old in (1, 2, 3, 4, 5, 6):
    db = sqlite3.connect(':memory:')
    db.execute('PRAGMA foreign_keys=ON')
    def run(prefix):
        for sql in create:
            if sql.startswith(prefix): db.execute(sql)
    run('CREATE TABLE pages ')
    if old >= 2: run('CREATE TABLE sources ')
    if old >= 3:
        run('CREATE TABLE catalog_versions '); run('CREATE INDEX catalog_'); run('CREATE TABLE catalog_pages ')
    if old >= 4: run('CREATE TABLE source_checks ')
    if old >= 5: db.execute(alter)
    if old >= 6: db.execute(partial); db.execute(progress)
    if old < 2: run('CREATE TABLE sources ')
    if old < 3:
        run('CREATE TABLE catalog_versions '); run('CREATE INDEX catalog_'); run('CREATE TABLE catalog_pages ')
    if old < 4: run('CREATE TABLE source_checks ')
    if old < 5: db.execute(alter)
    if old < 6: db.execute(partial); db.execute(progress)
    for source_url, post in [('page A','post A'),('page B','post B'),('page B','post C')]:
        db.execute('INSERT INTO catalog_versions(series,series_key,chapter,source,post) VALUES (?,?,?,?,?)', ('Solo Leveling','solo leveling','60',source_url,post))
    assert db.execute('SELECT count(*) FROM catalog_versions WHERE series_key=? AND chapter=?', ('solo leveling','60')).fetchone()[0] == 3
    db.execute('INSERT OR IGNORE INTO catalog_versions(series,series_key,chapter,source,post) VALUES (?,?,?,?,?)', ('Solo Leveling','solo leveling','60','page A','post A'))
    assert db.execute('SELECT count(*) FROM catalog_versions').fetchone()[0] == 3
    version_id = db.execute('SELECT id FROM catalog_versions LIMIT 1').fetchone()[0]
    db.execute('INSERT INTO catalog_pages VALUES (?,?,?)', (version_id,0,'content://sample'))
    db.execute('DELETE FROM catalog_versions WHERE id=?', (version_id,))
    assert db.execute('SELECT count(*) FROM catalog_pages').fetchone()[0] == 0
print('Schema migration and alternative-source smoke tests passed for versions 1 through 6.')
