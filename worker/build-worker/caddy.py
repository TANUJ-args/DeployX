from urllib.parse import quote

import requests


class RouteUpdateUncertain(RuntimeError):
    pass


def route_payload(project_id: str, hostname: str, upstream_host: str, port: int) -> dict:
    return {
        "@id": f"deployx-project-{project_id}",
        "match": [{"host": [hostname]}],
        "handle": [{"handler": "reverse_proxy", "upstreams": [{"dial": f"{upstream_host}:{port}"}]}],
        "terminal": True,
    }


def update_route(admin_url: str, server: str, desired: dict) -> None:
    url = f"{admin_url.rstrip('/')}/config/apps/http/servers/{quote(server, safe='')}/routes"
    hostname = desired["match"][0]["host"][0]
    with requests.Session() as session:
        session.trust_env = False
        for _ in range(3):
            response = session.get(url, timeout=5, allow_redirects=False)
            if response.status_code != 200 or not response.headers.get("ETag"):
                raise RuntimeError(f"Cannot read Caddy routes with an ETag (HTTP {response.status_code})")
            routes = response.json()
            if not isinstance(routes, list):
                raise RuntimeError("Caddy HTTP server routes must be an array")
            other_routes = [route for route in routes if route.get("@id") != desired["@id"]]
            if any(
                hostname in {host.lower() for host in match.get("host", [])}
                for route in other_routes for match in route.get("match", [])
            ):
                raise ValueError("Caddy hostname is already assigned to another route")
            try:
                result = session.patch(
                    url, json=[desired, *other_routes], headers={"If-Match": response.headers["ETag"]},
                    timeout=5, allow_redirects=False,
                )
                if result.status_code == 412:
                    continue
                if 200 <= result.status_code < 300:
                    return
                if result.status_code < 500:
                    raise RuntimeError(f"Caddy rejected route update (HTTP {result.status_code})")
            except requests.RequestException:
                pass

            # A timed-out write may have been applied. Keep both containers if its outcome is unknown.
            try:
                current = session.get(url, timeout=5, allow_redirects=False)
                current_routes = current.json() if current.status_code == 200 else None
                if isinstance(current_routes, list) and desired in current_routes:
                    return
            except requests.RequestException:
                pass
            raise RouteUpdateUncertain("Caddy route update could not be confirmed. Both containers were retained.")
    raise RuntimeError("Caddy routes changed during each update attempt")
