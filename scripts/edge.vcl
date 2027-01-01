vcl 4.1;

# What a CDN in front of the application has to do: a page is shared, so cookies never reach it.
backend default {
    .host = "127.0.0.1";
    .port = "8080";
}

sub vcl_recv {
    if (req.method == "GET" || req.method == "HEAD") {
        // PrimeFaces renders the preset and the direction a visitor chose from these two cookies.
        if (req.http.Cookie ~ "(^|;\s*)primefaces\.(theme|dir)=") {
            return (pass);
        }
        // The API is personal, all but the board: never cached, and the cookie must reach it.
        if (req.url ~ "^/api/" && req.url != "/api/board") {
            return (pass);
        }
        unset req.http.Cookie;
    }
}

sub vcl_deliver {
    if (obj.hits > 0) {
        set resp.http.X-Cache = "HIT";
    } else {
        set resp.http.X-Cache = "MISS";
    }
}
