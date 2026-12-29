"""A starting point for a CineBox provider. Replace the three functions with your source."""
import json
import sys


def check(request):
    """Called by the Test button: are the settings right and is the source reachable?"""
    return {"ok": True}


def search(request):
    """Films matching request["query"]. Each needs an "id" and a "title"."""
    query = request["query"]
    title = query.get("title") or "Unknown"
    return {"results": [{"id": "1", "title": title, "year": query.get("year")}]}


def details(request):
    """Everything about the film with request["id"]. Leave out what you don't know."""
    return {"movie": {"id": request["id"], "title": "Unknown", "plot": "Fill me in."}}


OPERATIONS = {"check": check, "search": search, "details": details}

request = json.load(sys.stdin)
try:
    response = OPERATIONS[request["op"]](request)
except Exception as failure:
    print(repr(failure), file=sys.stderr)  # logs go to stderr, never stdout
    response = {"error": {"code": "UNAVAILABLE", "detail": type(failure).__name__}}

json.dump(response, sys.stdout, ensure_ascii=False)
