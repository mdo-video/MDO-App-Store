"""Private release source switching, isolated from the public catalog identity.

Opt-in only. A dedicated read-only GitHub credential is used exclusively for
the explicit private source repositories; the Store publishing token is never
replaced globally. No authenticated URL is persisted in the catalog.
"""
import os
import re
import subprocess

OWNER = "mdo-video"
# Logical catalog identity stays unchanged across migration; mixed repositories
# keep their public site/free APK, with only the paid app's source moved.
PRIVATE_PAID_SOURCES = {
    "Acqua/Acqua": "Acqua",
    "Booth/Booth Camera": "Booth",
    "Booth/Booth Control": "Booth",
    "Booth/Booth Tablet": "Booth",
    "Conti/Conti": "Conti",
    "Doppia/Doppia": "Doppia",
    "KelvinMeter/KelvinMeter": "KelvinMeter",
    "MDO-App-Store/MDO AI": "MDO-AI-Releases",
    "MDO-Skip/MDO Skip": "MDO-Skip",
    "MotionCues/MotionCues": "MotionCues",
    "PromptBox/Prisma": "PromptBox",
    "Rifornimento/Rifornimento": "Rifornimento-Releases",
    "Silent/Silent": "Silent",
    "Trading/Trading": "Trading",
}
SOURCES = frozenset(PRIVATE_PAID_SOURCES.values())


def enabled():
    return os.environ.get("MDO_PRIVATE_APK_SOURCES_ENABLED") == "true"


def source_for(repo, label, paid, migration=None):
    if migration is None:
        migration = enabled()
    if not migration or not paid:
        return repo, False
    source = PRIVATE_PAID_SOURCES.get(repo + "/" + label)
    if source is None:
        raise ValueError("No explicitly approved private APK source: " + repo + "/" + label)
    return source, True


def grouped_specs(spec, rules, migration=None):
    """Split the public Store/free releases from the paid MDO AI source."""
    repo = spec["repo"]
    assets = spec.get("assets")
    if not assets:
        source, private = source_for(repo, spec["name"],
            rules.get(repo + "/" + spec["name"], {}).get("mode") == "paid", migration)
        return [(spec, source, private)]
    groups = {}
    for filename, label in assets.items():
        source, private = source_for(repo, label,
            rules.get(repo + "/" + label, {}).get("mode") == "paid", migration)
        groups.setdefault((source, private), {})[filename] = label
    return [(dict(spec, assets=group), source, private)
            for (source, private), group in groups.items()]


def github(*args, private=False):
    """Run GitHub CLI with scoped authentication; never print any token."""
    env = None
    if private:
        token = os.environ.get("MDO_APK_SOURCE_TOKEN")
        if not token:
            raise RuntimeError("Private APK sources require a scoped read-only credential")
        env = dict(os.environ, GH_TOKEN=token, GH_HOST="github.com", GH_PROMPT_DISABLED="1")
    return subprocess.check_output(["gh", *args], text=True, env=env)


def assert_private(source):
    if source not in SOURCES:
        raise ValueError("Unexpected private source repository")
    if github("api", "repos/" + OWNER + "/" + source, "--jq", ".private", private=True).strip() != "true":
        raise RuntimeError("Paid APK source is not confirmed private: " + source)


def download_asset(source, tag, filename, directory, private=False):
    if not re.fullmatch(r"[A-Za-z0-9._+-]+\.apk", filename, re.I) or not tag or tag.startswith("-"):
        raise ValueError("Invalid APK release asset")
    if private and source not in SOURCES:
        raise ValueError("Unexpected private source repository")
    github("release", "download", tag, "--repo", OWNER + "/" + source,
           "--pattern", filename, "--dir", str(directory), private=private)
