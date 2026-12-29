"""Film details from Wikidata and English Wikipedia. Standard library only."""
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

WIKIPEDIA = "https://en.wikipedia.org/w/api.php"
WIKIDATA = "https://www.wikidata.org/w/api.php"


class Failed(Exception):
    def __init__(self, code, detail="", retry=None):
        super().__init__(detail)
        self.code, self.detail, self.retry = code, detail, retry


def get(url, **params):
    params.update(format="json", formatversion="2")
    request = urllib.request.Request(
        url + "?" + urllib.parse.urlencode(params),
        headers={"User-Agent": "CineBox-provider/0.1"})
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        if error.code == 429:
            wait = error.headers.get("Retry-After", "")
            raise Failed("RATE_LIMITED", "HTTP 429", int(wait) if wait.isdigit() else None)
        raise Failed("BLOCKED" if error.code == 403 else "UNAVAILABLE", f"HTTP {error.code}")
    except urllib.error.URLError as error:
        raise Failed("UNAVAILABLE", str(error.reason))


def pages(**params):
    found = get(WIKIPEDIA, action="query", prop="pageprops|pageimages|extracts|description",
                piprop="thumbnail", pithumbsize=500, pilicense="any",
                exintro=1, explaintext=1, exlimit="max", **params)
    return sorted(found.get("query", {}).get("pages", []), key=lambda p: p.get("index", 0))


def year_in(text):
    match = re.search(r"\b(18|19|20)\d\d\b", text or "")
    return int(match.group()) if match else None


def is_film(page):
    # "1975 Indian action film" or "Indian film", but not "film director" or "1975 in film".
    described = page.get("description", "").lower()
    return bool(re.match(r"(18|19|20)\d\d\b(?! in film).*\b(film|movie)\b", described)
                or re.fullmatch(r"([\w-]+ ){0,3}(film|movie)( by .+)?", described))


def summary(page):
    result = {
        "id": page["pageprops"]["wikibase_item"],
        "title": re.sub(r"\s*\([^)]*film\)$", "", page["title"]),
        "year": year_in(page.get("description")),
        "overview": (page.get("extract") or "")[:2000],
        "poster": page.get("thumbnail", {}).get("source"),
    }
    return {key: value for key, value in result.items() if value}


def search(request):
    query = request["query"]
    if "id" in query:
        return {"results": [summary_of(query["id"])]}

    wanted = f'{query.get("title", "")} {query.get("year", "")} film'.strip()
    films = [summary(page) for page in pages(generator="search", gsrsearch=wanted, gsrlimit=10)
             if "wikibase_item" in page.get("pageprops", {}) and is_film(page)]
    return {"results": films}


def entity(item):
    found = get(WIKIDATA, action="wbgetentities", ids=item,
                props="claims|labels|sitelinks", languages="en|mul")
    data = found.get("entities", {}).get(item)
    if not data or "missing" in data:
        raise Failed("NOT_FOUND")
    return data


def summary_of(item):
    data = entity(item)
    title = data.get("sitelinks", {}).get("enwiki", {}).get("title")
    if title:
        return summary(pages(titles=title)[0])
    return {"id": item, "title": label_of(data) or item}


def label_of(data):
    labels = data.get("labels", {})
    return (labels.get("en") or labels.get("mul") or {}).get("value")


def values(data, prop):
    for claim in data.get("claims", {}).get(prop, []):
        snak = claim.get("mainsnak", {})
        if claim.get("rank") != "deprecated" and "datavalue" in snak:
            yield snak["datavalue"]["value"], claim.get("qualifiers", {})


def items(data, prop, most=20):
    return [value["id"] for value, _ in values(data, prop)][:most]


def names_for(ids):
    names, ids = {}, list(dict.fromkeys(ids))
    for start in range(0, len(ids), 50):
        found = get(WIKIDATA, action="wbgetentities", ids="|".join(ids[start:start + 50]),
                    props="labels", languages="en|mul")
        for key, data in found.get("entities", {}).items():
            if label_of(data):
                names[key] = label_of(data)
    return names


def details(request):
    item = request["id"]
    if not re.fullmatch(r"Q\d+", item):
        raise Failed("NOT_FOUND", "not a Wikidata id")
    data = entity(item)

    cast = []
    for value, qualifiers in list(values(data, "P161"))[:30]:
        role = qualifiers.get("P453", [{}])[0].get("datavalue", {}).get("value", {}).get("id")
        written = qualifiers.get("P4633", [{}])[0].get("datavalue", {}).get("value")
        cast.append((value["id"], role, written))

    groups = {"directors": "P57", "writers": "P58", "studios": "P272",
              "genres": "P136", "country": "P495", "language": "P364"}
    found = {key: items(data, prop) for key, prop in groups.items()}
    everyone = [i for group in found.values() for i in group]
    everyone += [i for actor, role, _ in cast for i in (actor, role) if i]
    names = names_for(everyone)

    named = {key: [names[i] for i in group if i in names] for key, group in found.items()}
    movie = {key: named[key] for key in ("directors", "writers", "studios", "genres")}
    # Wikidata calls a genre "drama film"; a film's genre is just "drama".
    movie["genres"] = [re.sub(r" film$", "", genre).capitalize() for genre in movie["genres"]]

    title = data.get("sitelinks", {}).get("enwiki", {}).get("title")
    page = pages(titles=title)[0] if title else {}
    movie.update(summary(page) if "pageprops" in page else {})
    movie["id"] = item
    movie["title"] = movie.get("title") or label_of(data)
    movie["plot"] = movie.pop("overview", None)
    movie["country"] = next(iter(named["country"]), None)
    movie["language"] = next(iter(named["language"]), None)
    movie["actors"] = [
        {"name": names[actor], **({"role": names.get(role) or written} if names.get(role) or written else {})}
        for actor, role, written in cast if actor in names]

    dates = sorted(value["time"][1:11] for value, _ in values(data, "P577")
                   if value.get("precision", 0) >= 11)
    if dates:
        movie["releaseDate"] = movie["premiered"] = dates[0]
        movie["year"] = int(dates[0][:4])
    minutes = [round(float(value["amount"])) for value, _ in values(data, "P2047")
               if value.get("unit", "").endswith("Q7727")]
    if minutes:
        movie["runtime"] = minutes[0]
    for value, _ in values(data, "P345"):
        movie["externalIds"] = {"imdb": value}
        break

    return {"movie": {key: value for key, value in movie.items() if value}}


def check(request):
    entity("Q42")
    return {"ok": True}


request = json.load(sys.stdin)
try:
    response = {"search": search, "details": details, "check": check}[request["op"]](request)
except Failed as failed:
    error = {"code": failed.code, "detail": failed.detail}
    if failed.retry:
        error["retryAfterSeconds"] = failed.retry
    response = {"error": error}

json.dump(response, sys.stdout, ensure_ascii=False)
