"""Run exported Room DDL, actual migration SQL and DAO queries on a temporary SQLite database."""
import json
from pathlib import Path
import re
import sqlite3

ROOT = Path(__file__).resolve().parents[1] / 'core/database'
SCHEMAS = ROOT / 'schemas/com.aninya.core.database.AniNyaDatabase'
SRC = ROOT / 'src/main/kotlin/com/aninya/core/database'
MIGRATIONS = (SRC / 'AniNyaDatabase.kt').read_text()
LATEST = int(re.search(r'version = (\d+),', MIGRATIONS)[1])


def fresh(version):
    db = sqlite3.connect(':memory:')
    db.execute('PRAGMA foreign_keys=ON')
    schema = json.loads((SCHEMAS / f'{version}.json').read_text())['database']
    for entity in schema['entities']:
        ddl = [entity['createSql']] + [i['createSql'] for i in entity.get('indices', [])]
        for sql in ddl + entity.get('contentSyncTriggers', []):
            db.execute(sql.replace('${TABLE_NAME}', entity['tableName']))
    return db


def shape(db):
    result = {}
    for kind, name, sql in db.execute("SELECT type,name,sql FROM sqlite_master WHERE sql IS NOT NULL"):
        if kind == 'table' and 'VIRTUAL' not in sql:
            result[name] = (sorted(row[1:] for row in db.execute(f'PRAGMA table_info("{name}")')),
                            db.execute(f'PRAGMA foreign_key_list("{name}")').fetchall())
        else:
            result[name] = re.sub(r'[\s`"]+', '', sql).lower()
    return result


def columns(db, table):
    return {row[1] for row in db.execute(f'PRAGMA table_info("{table}")')}


def migrate(db, version):
    block = MIGRATIONS.split(f'val MIGRATION_{version}_')[1].split('\n            }')[0]
    if version == 4 and 'showInHistory' in columns(db, 'episode_progress'):
        block = block.split('// Older jobs')[1]
    if version == 7 and 'rewatchCount' not in columns(db, 'library_entry'):
        assert 'MIGRATION_3_4.migrate(db)' in block
        block = MIGRATIONS.split('val MIGRATION_3_4')[1].split('\n            }')[0]
    commands = block.split('db.execSQL(')[1:]
    assert commands or version == 7, version
    for cmd in commands:
        sql = cmd.split('"""')[1] if '"""' in cmd else ''.join(re.findall('"([^"]*)"', cmd))
        db.execute(sql)
    expected, actual = shape(fresh(version + 1)), shape(db)
    # Stable adds library columns at 4. Preview adds them at 8. Room validates
    # the final schema, and the historical 5–7 exports describe Preview.
    if version in (4, 5, 6) and 'userNote' in columns(db, 'library_entry'):
        expected['library_entry'] = shape(fresh(8))['library_entry']
    if version >= 3 and 'userNote' in columns(db, 'library_entry'):
        # Room omits the SQL default on the Kotlin field in the stable export.
        fields, refs = actual['library_entry']
        actual['library_entry'] = ([(name, typ, required, None if name == 'rewatchCount' else default, pk)
                                    for name, typ, required, default, pk in fields], refs)
    diff = [k for k in expected.keys() | actual.keys() if expected.get(k) != actual.get(k)]
    assert not diff, (version, diff)
    print(f'Migration {version} -> {version+1} OK')


def queries(db):
    result = {}
    for file in (SRC / 'dao').glob('*.kt'):
        for triple, inline, name in re.findall(
                r'@Query\(\s*(?:"""(.*?)"""|"([^"]+)")\s*,?\s*\)\s*(?:suspend )?fun (\w+)',
                file.read_text(), re.S):
            sql = (triple or inline).strip()
            db.execute('EXPLAIN ' + sql, {k: 1 for k in re.findall(r':(\w+)', sql)})
            result[name] = sql
    print('SQL checks OK')
    return result


def check_release_upgrades():
    for start in range(4, 8):
        db = fresh(start)
        extra = ',rewatchCount' if start == 4 else ''
        value = ',0' if start == 4 else ''
        db.execute(f"""INSERT INTO library_entry(animeId,status,watchedEpisodesCount,score,
                    notifyNewEpisodes,lastNotifiedEpisode,updatedAt{extra}) VALUES('A','WATCHING',5,9,1,1,50{value})""")
        db.execute("""INSERT INTO episode_progress(animeId,episodeNumber,durationMs,watchedAt,isWatched,positionMs)
                    VALUES('A',1,420000,1,1,4500)""")
        db.execute("""INSERT INTO download_entry(animeId,episodeNumber,providerId,voiceover,quality,
                    localFilePath,status,progress,totalBytes,updatedAt)
                    VALUES('A',1,'p','v','720p','old.mp4','COMPLETED',1,123,5)""")
        if start == 4:
            db.execute("UPDATE library_entry SET rewatchCount = 3, userNote = 'заметка'")
        else:
            db.execute("UPDATE episode_progress SET showInHistory = 0")
            db.execute("UPDATE download_entry SET workId = 'job'")
        if start >= 6:
            db.execute("UPDATE episode_progress SET repeatCount = 2")
        for version in range(start, LATEST):
            migrate(db, version)
        assert db.execute('SELECT rewatchCount,userNote FROM library_entry').fetchone() == (
            (3, 'заметка') if start == 4 else (0, None))
        assert db.execute('SELECT positionMs,showInHistory,repeatCount FROM episode_progress').fetchone() == (
            4500, int(start == 4), 2 if start >= 6 else 0)
        assert db.execute('SELECT localFilePath,workId FROM download_entry').fetchone() == (
            'old.mp4', None if start == 4 else 'job')
        assert db.execute('PRAGMA integrity_check').fetchone() == ('ok',)
        db.close()


def check():
    check_release_upgrades()
    db = fresh(1)
    db.execute("""INSERT INTO anime_cache(id,titleRu,synonymsJson,status,kind,genresJson,updatedAt)
        VALUES('A','ПРИВЕТ','[]','ONGOING','TV','[]',1)""")
    db.execute("INSERT INTO episode_progress VALUES('A',1,456,1000,0,'p','v',5)")
    db.execute("INSERT INTO download_entry VALUES('A',1,'p','v','720','old','COMPLETED',1,123,5)")
    for t in (1, 2):
        db.execute("""INSERT INTO sync_queue(tracker,animeId,action,payloadJson,retryCount,createdAt)
            VALUES('MAL','A','UPSERT_RATE','{}',0,?)""", (t,))
    for version in range(1, LATEST):
        migrate(db, version)
    q = queries(db)
    assert db.execute(q['observeTotals']).fetchone() == (0, 0)
    assert db.execute(q['observeViewingTotals']).fetchone() == (0, 0, 0)
    for title, episodes in [('P', 4), ('Q', -1), ('R', 8)]:
        db.execute('''INSERT INTO library_entry(animeId,status,watchedEpisodesCount,score,
                      notifyNewEpisodes,lastNotifiedEpisode,updatedAt,rewatchCount) VALUES(?,'WATCHING',?,0,1,1,50,0)''',
                   (title, episodes))
    assert db.execute(q['observeTotals']).fetchone() == (3, 12)
    assert len(db.execute(q['observeLibraryStats']).fetchall()) == 3
    assert db.execute(q['observeViewingTotals']).fetchone() == (12, 0, 288)
    # One regular episode already included by its tracker, a special and a title outside the library.
    for row in [('P', 1, 600000, 1), ('P', -1500, 0, 0), ('S', 1, 420000, 0)]:
        db.execute("""INSERT INTO episode_progress
            (animeId,episodeNumber,durationMs,repeatCount,watchedAt,isWatched,positionMs)
            VALUES(?,?,?,?,1,1,1)""", row)
    assert db.execute(q['observeViewingTotals']).fetchone() == (15, 1, 315)
    mark = dict(animeId='P', episodeNumber=6, previous=1, revision=50)
    assert db.execute(q['updateLastNotifiedEpisode'], dict(mark, revision=49)).rowcount == 0
    assert db.execute(q['updateLastNotifiedEpisode'], mark).rowcount == 1
    assert db.execute(q['updateLastNotifiedEpisode'], mark).rowcount == 0
    def superseded(remote):
        return db.execute(q['supersedesRemote'], dict(animeId='A', remoteTime=remote)).fetchone()[0]
    assert superseded(2) and not superseded(3)
    db.execute(q['recordLocalEdit'], dict(animeId='A', changedAt=100))
    assert superseded(0) and superseded(100) and not superseded(101)
    assert db.execute(q['searchFts'], dict(ftsQuery='прив*', limit=5)).fetchone()[0] == 'A'
    db.execute("UPDATE anime_cache SET titleRu='Мир' WHERE id='A'")
    assert not db.execute(q['searchFts'], dict(ftsQuery='прив*', limit=5)).fetchall()
    assert db.execute(q['searchFts'], dict(ftsQuery='мир', limit=5)).fetchone()[0] == 'A'
    assert db.execute(q['observeWatchHistory'], dict(limit=20)).fetchall()
    db.execute(q['clearHistory'])
    assert db.execute(q['observeViewingTotals']).fetchone() == (15, 1, 315)
    assert not db.execute(q['observeWatchHistory'], dict(limit=20)).fetchall()
    assert db.execute(q['getForEpisode'], dict(animeId='A', episodeNumber=1)).fetchone()[2] == 456
    assert db.execute(q['observeContinueWatching'], dict(limit=20)).fetchall()
    key = dict(animeId='A', episodeNumber=1, providerId='p', voiceover='v', quality='720')
    assert db.execute(q['getEntry'], key).fetchone()[5] == 'old'
    for k in ['providerId', 'voiceover', 'quality']:
        assert not db.execute(q['getEntry'], {**key, k: 'other'}).fetchall()
    for provider, quality in [('q', '720'), ('p', '1080')]:
        db.execute("""INSERT INTO download_entry
            VALUES('A',1,?,'v',?,'other','COMPLETED',1,456,NULL,7)""", (provider, quality))
    db.execute("UPDATE download_entry SET workId='new',status='DOWNLOADING' WHERE providerId='q'")
    other = {**key, 'providerId': 'q'}
    assert db.execute(q['pause'], dict(**other, workId='stale', now=1)).rowcount == 0
    assert db.execute(q['pause'], dict(**other, workId='new', now=1)).rowcount == 1
    assert db.execute(q['updateWork'], dict(**other, workId='new', now=2, status='COMPLETED',
                                            path='bad', bytes=123, progress=1)).rowcount == 0
    assert db.execute(q['delete'], dict(**key, workId='stale', path='old')).rowcount == 0
    assert db.execute(q['delete'], dict(**key, workId=None, path='old')).rowcount == 1
    assert db.execute('SELECT COUNT(*) FROM download_entry').fetchone()[0] == 2
    assert db.execute('SELECT accountId,createdAt FROM sync_queue').fetchall() == [(0, 2)]
    owner = dict(tracker='MAL', accountId=17)
    assert not db.execute(q['peekBatch'], dict(**owner, afterId=0, limit=50)).fetchall()
    db.execute(q['claimLegacy'], owner)
    first = db.execute(q['peekBatch'], dict(**owner, afterId=0, limit=50)).fetchone()[0]
    for account in [17, 18]:
        db.execute("""INSERT OR REPLACE INTO sync_queue
            (tracker,accountId,animeId,action,payloadJson,retryCount,createdAt)
            VALUES('MAL',?,'A','DELETE_RATE','{}',0,3)""", (account,))
    assert not db.execute(q['isCurrent'], dict(**owner, id=first)).fetchone()[0]
    db.execute(q['acknowledge'], dict(id=first))
    assert db.execute('SELECT COUNT(*) FROM sync_queue').fetchone()[0] == 2
    job = db.execute(q['peekBatch'], dict(**owner, afterId=0, limit=50)).fetchone()[0]
    assert db.execute(q['isCurrent'], dict(**owner, id=job)).fetchone()[0]
    assert not db.execute(q['isCurrent'], dict(owner, accountId=18, id=job)).fetchone()[0]
    for _ in range(5):
        db.execute(q['incrementRetry'], dict(id=job))
    assert not db.execute(q['peekBatch'], dict(**owner, afterId=0, limit=50)).fetchall()
    assert db.execute(q['hasPending'], dict(**owner, animeId='A')).fetchone()[0]
    assert db.execute(q['retryFailed'], owner).rowcount == 1
    assert db.execute('PRAGMA integrity_check').fetchall() == [('ok',)]
    assert not db.execute('PRAGMA foreign_key_check').fetchall()
    print('History, resume, FTS, downloads and account-owned outbox OK')


if __name__ == '__main__':
    check()
