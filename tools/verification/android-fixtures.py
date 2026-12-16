#!/usr/bin/env python3
"""SpinLog fixtures: deterministic fictional data, no input files or network."""
import argparse
import json
from datetime import datetime, timedelta, timezone
from hashlib import sha256
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile, ZipInfo

JST = timezone(timedelta(hours=9))
UTC = timezone.utc
TRACKS = (
    ("Kamome no Yoin — 試験用の長い楽曲名：冬の静けさと海辺を歩く靴音の記憶", "Nami Test Collective", "Paper Jukebox", "0000000000000000000QA1"),
    ("夕凪の試験曲・A版", "Nami Test Collective", "Paper Jukebox", "0000000000000000000QA2"),
    ("夕凪の試験曲・A版", "Nami Test Collective", "Paper Jukebox", "0000000000000000000QA3"),
    ("長い英語の試験曲名 An Entirely Fictional Phrase for the Film of a Very Small Sky", "Synthetic Kumo Ensemble", "Imaginary Rain", "0000000000000000000QA4"),
)
def jst(s):
    return datetime.fromisoformat(s).replace(tzinfo=JST).astimezone(UTC).strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"

def track(ts, duration, which, platform="android", skip=False):
    name, artist, album, uri = TRACKS[which]
    return dict(ts=jst(ts), platform=platform, ms_played=duration, conn_country="JP",
                master_metadata_track_name=name, master_metadata_album_artist_name=artist,
                master_metadata_album_album_name=album, spotify_track_uri="spotify:track:"+uri,
                reason_start="playbtn", reason_end="fwdbtn" if skip else "trackdone", skipped=skip,
                shuffle=False, offline=False, incognito_mode=False)

def encode(data):
    return json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")

def archive(path, entries):
    with ZipFile(path, mode="x", compression=ZIP_STORED, allowZip64=False) as out:
        for name, body in entries:
            out.writestr(ZipInfo(name, (2024, 2, 29, 0, 0, 0)), body)

def main():
    cli=argparse.ArgumentParser()
    cli.add_argument("new_output_directory", type=Path)
    cli.add_argument("--large", type=int, default=0, choices=(0, 50_000, 100_000))
    options=cli.parse_args()
    dest=options.new_output_directory
    dest.mkdir(exist_ok=False, parents=True)
    music=[
        track("2023-10-02T21:35", 180_000, 0),
        track("2024-02-29T23:59:59.999", 130_000, 1, "iOS"),
        track("2024-03-01T00:00", 30_000, 1),
        track("2024-05-07T14:00", 29_999, 2, skip=True),
        track("2024-06-01T12:00", 60_000, 0, "Windows"),
        track("2024-06-01T12:00", 0, 3, "tv", skip=True),
        track("2024-06-01T12:00", 250_000, 2, "iOS"),
        track("2025-01-20T19:30", 190_000, 0),
        track("2025-04-10T16:14", 95_000, 3, "Windows"),
    ]
    podcast=dict(ts=jst("2025-04-10T16:19"), platform="web_player", conn_country="JP",
                 ms_played=1_000_000, episode_name="Fictional talk test only", episode_show_name="Synthetic FM",
                 spotify_episode_uri="spotify:episode:0000000000000000000QE1")
    video=track("2025-04-10T16:20", 50_000, 1, "tv")
    with_new=[music[4], track("2025-04-11T12:05", 90_000, 0, "Android tablet")]
    archive(dest / "A-qa-fixture.zip", [
        ("Streaming_History_Audio_2024_0.json", encode(music + [podcast])),
        ("Streaming_History_Video_2025_0.json", encode([video])),
    ])
    archive(dest / "B-qa-overlap.zip", [("Streaming_History_Audio_2025_1.json", encode(with_new))])
    # Deliberately cross the real import path's 1,000-row insertion batch.
    rollback_start = datetime(2025, 4, 12, 12)
    valid_but_rolled_back = [
        track((rollback_start + timedelta(minutes=idx)).isoformat(), 777_888 + idx, 0)
        for idx in range(1_001)
    ]
    archive(dest / "C-qa-malformed.zip", [
        ("Streaming_History_Audio_2025_2.json", encode(valid_but_rolled_back)[:-1] + b",{"),
    ])
    if options.large:
        start=datetime(2024, 1, 1)
        events=[]
        for idx in range(options.large):
            timestamp=(start+timedelta(minutes=idx*11)).isoformat()
            events.append(track(timestamp, 30_000+(idx % 300)*900, idx % 4, platform=("android", "tv", "Windows", "iOS")[idx%4]))
        archive(dest / f"D-qa-perf-{options.large}.zip", [("Streaming_History_Audio_2024_1.json", encode(events))])
    stats=dict(fixtures={p.name:sha256(p.read_bytes()).hexdigest() for p in sorted(dest.iterdir())},
        A_raw_rows=len(music)+2, A_music_rows=len(music),
        A_music_at_least_30_seconds_rows=sum(e["ms_played"] >=30000 for e in music),
        A_music_at_least_30_seconds_ms=sum(e["ms_played"] for e in music if e["ms_played"] >=30000),
        B_insert=1, B_duplicate=1, B_added_ms=90_000, C_valid_preceding_bad_syntax=1001, C_insert=0, test_only=True)
    (dest / "expected.json").write_text(json.dumps(stats, indent=2)+"\n", encoding="utf-8")
    print(json.dumps(stats, indent=2))

if __name__ == "__main__":
    main()
