"""Index a user-selected directory without unpacking its dumps or editing its files."""
import os
import re
import stat
import struct
from dataclasses import dataclass
from pathlib import Path

from porter import dumps, profiles
from porter.upstream import BuildError, nsp


@dataclass
class Game:
    title: int
    bases: list
    updates: list
    dlc: list
    mods: list

    @property
    def base(self):
        # Prefer a base that already contains an update, then its version tag.
        merged = {path for _, path in self.updates}
        return max(self.bases, key=lambda path: (path in merged, nsp.version_of(path) or 0, str(path)),
                   default=None)

    def packages(self):
        base = self.base
        other_bases = set(self.bases) - {base}
        related = (path for _, path in self.updates)
        extra = (path for _, _, path in self.dlc)
        return tuple(dict.fromkeys(path for path in (base, *related, *extra) if path and path not in other_bases))

    def describe(self):
        base = self.base
        game, android = profiles.by_title(self.title)
        name = game.get('name', game.id) if game else re.sub(r'\s+\[.*', '', self.packages()[0].stem)
        support = 'missing_base' if base is None else 'unsupported'
        version = ''
        if base and game and android:
            files = set(self.packages())
            family = {'base': base, 'updates': [(v, p) for v, p in self.updates if p in files],
                      'dlc': [(t, v, p) for t, v, p in self.dlc if p in files]}
            try:
                versions = game.builds()
                chosen = max(nsp.nsp_versions(family, versions), key=nsp.vnum)
                version = versions.get(chosen, {}).get('display') or chosen
                support = 'derived' if chosen not in versions else 'wip' if android.status == 'wip' else 'supported'
            except (BuildError, ValueError):
                support = 'unsupported'
        return {'id': f'{self.title:016X}', 'name': name, 'support': support, 'version': version,
                'requires_bc': bool(android and 'bcn' in android.requires),
                'base': base is not None, 'updates': len(set(self.updates)),
                'dlc': len({title for title, _, _ in self.dlc}), 'mods': len(self.mods),
                'bytes': sum(path.stat().st_size for path in self.packages())}


def scan(directory, keys=None):
    root = Path(directory).expanduser().resolve(strict=True)
    if not root.is_dir():
        raise ValueError('The PC game library must be a directory.')
    games, skipped, mods, untagged = {}, [], [], {}
    header_key = nsp.header_key(keys) if keys else None
    for folder, dirs, files in os.walk(root):
        folder = Path(folder)
        safe_dirs = []
        for name in sorted(dirs):
            try:
                info = (folder / name).lstat()
            except OSError:
                continue
            if stat.S_ISDIR(info.st_mode) and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
                safe_dirs.append(name)
        dirs[:] = safe_dirs
        if folder.name.casefold() == 'contents' and folder.parent.name.casefold() == 'atmosphere':
            mods.extend(folder / name for name in dirs if re.fullmatch(r'01[0-9a-fA-F]{14}', name)
                        and any((folder / name / kind).is_dir() for kind in ('romfs', 'exefs')))
            dirs.clear()
            continue
        for name in sorted(files):
            file = folder / name
            extension = file.suffix.lower().lstrip('.')
            if extension not in (*dumps.EXTS, 'nup') or file.is_symlink():
                continue
            candidate = file.resolve()
            if not candidate.is_relative_to(root) or not candidate.is_file():
                continue
            if extension == 'nup':
                skipped.append({'name': file.name, 'support': 'unsupported_format'})
                continue
            try:
                if not candidate.stat().st_size:
                    skipped.append({'name': file.name, 'support': 'unreadable'})
                    continue
                titles = nsp.titles_of(candidate, header_key)
                if not titles:
                    # Accept a title tag as a fallback only for a recognizable container.
                    with candidate.open('rb') as stream:
                        recognizable = bool(nsp.dump_files(stream))
                    title = nsp.title_of(candidate) if recognizable else None
                    if recognizable and title is None:
                        untagged.setdefault(folder, []).append(candidate)
                        continue
                    titles = [title] if title is not None else []
            except (OSError, ValueError, OverflowError, struct.error):
                titles = []
            titles = [title for title in titles if (title >> 56) == 1]
            if not titles:
                skipped.append({'name': file.name, 'support': 'unreadable'})
                continue
            version = nsp.version_of(candidate)
            first = None
            for title in titles:
                low = title & 0xFFF
                family = (title & ~0xFFF) - (0x1000 if low not in (0, 0x800) else 0)
                if first is None:
                    first = family
                if family != first:
                    continue   # matches the porter's treatment of unrelated content in one dump
                game = games.setdefault(family, Game(family, [], [], [], []))
                if low == 0:
                    game.bases.append(candidate)
                elif low == 0x800:
                    game.updates.append((version, candidate))
                else:
                    game.dlc.append((title, version if len(titles) == 1 else None, candidate))
    # Match the porter's fallback only when a directory holds one untagged container
    # and one known family without a base. Never infer across separate game directories.
    related = {}
    for game in games.values():
        for folder in {file.parent for file in game.packages()}:
            related.setdefault(folder, []).append(game)
    for folder, files in untagged.items():
        nearby = related.get(folder, ())
        if len(files) == len(nearby) == 1 and not nearby[0].bases:
            nearby[0].bases.append(files[0])
        else:
            skipped.extend({'name': file.name, 'support': 'unknown_title'} for file in files)
    for mod in mods:
        game = games.get(int(mod.name, 16))
        if game:
            game.mods.append(mod)
    return games, skipped


def describe(games, skipped):
    entries = sorted((game.describe() for game in games.values()), key=lambda entry: entry['name'].casefold())
    return {'version': 1, 'games': entries, 'skipped': skipped}
