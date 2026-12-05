"""Check relative inline Markdown links against the files that ship in a clone."""

from pathlib import Path, PurePosixPath
import posixpath
import re
import subprocess
import unicodedata
from urllib.parse import unquote, urlsplit


def markdown_lines(path):
    fence = ""
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        marker = re.match(r"^\s*(`{3,}|~{3,})", line)
        if marker and not fence:
            fence = marker[1]
        elif fence:
            if line.strip().startswith(fence) and not line.strip().strip(fence[0]):
                fence = ""
        else:
            yield number, line


def anchors(lines):
    headings = set()
    explicit = set()
    for _, line in lines:
        explicit.update(re.findall(r'<(?:a|span)\s+(?:name|id)=["\']([^"\']+)["\']', line, re.I))
        heading = re.match(r"^\s{0,3}#{1,6}\s+(.+?)\s*#*\s*$", line)
        if not heading:
            continue
        label = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", heading[1]).strip().lower()
        slug = "".join(
            character for character in label
            if character in " _-" or unicodedata.category(character)[0] in "LMN"
        ).replace(" ", "-")
        anchor = slug
        suffix = 0
        while anchor in headings:
            suffix += 1
            anchor = f"{slug}-{suffix}"
        headings.add(anchor)
    return headings | explicit


def broken_links(root, files):
    destinations = files | {parent for file in files for parent in file.parents}
    documents = {file: list(markdown_lines(root / file)) for file in files if file.suffix.lower() == ".md"}
    sections = {file: anchors(lines) for file, lines in documents.items()}
    missing = []
    for file, lines in sorted(documents.items()):
        for number, line in lines:
            for link in re.finditer(r"\[[^\]\n]*\]\(([^)\s]+)\)", line):
                url = urlsplit(link[1])
                if url.scheme or url.netloc or not (url.path or url.fragment):
                    continue
                target = PurePosixPath(posixpath.normpath(file.parent / unquote(url.path))) if url.path else file
                if target not in destinations:
                    missing.append(f"{file}:{number} links to unpublished path {target}")
                elif url.fragment and target in sections and unquote(url.fragment) not in sections[target]:
                    missing.append(f"{file}:{number} links to missing section {target}#{url.fragment}")
    return missing


def main():
    root = Path(subprocess.check_output(["git", "rev-parse", "--show-toplevel"], text=True).strip())
    listing = subprocess.check_output(["git", "ls-files", "-z"], cwd=root)
    files = {PurePosixPath(name) for name in listing.decode().split("\0") if name}
    missing = broken_links(root, files)
    if missing:
        raise SystemExit("\n".join(missing))


if __name__ == "__main__":
    main()
