// Test-only 0.10 protocol fixture, excluded from the installed app.
package app.twinwave.core

/** The sender's filename, contact data and image bytes are absent from this page. */
internal object BrowserPage {
    fun render(card: Boolean, path: String, code: String): String {
        val heading = if (card) "A contact for you" else "A photo for you"
        val button = if (card) "Open contact" else "View photo"
        val hint = if (card) "Create a new contact in the preview, or open the downloaded .vcf in Files."
            else "Touch and hold the photo to save it, or use Share in the preview."
        return """
        <!doctype html>
        <html lang="en"><head>
        <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
        <meta name="theme-color" content="#f3f6f1"><title>Twinwave · Receive</title>
        <style>
        *{box-sizing:border-box}
        body{margin:0;background:#f3f6f1;color:#133730;font:17px/1.45 system-ui,-apple-system,sans-serif}
        main{width:min(100%,465px);margin:auto;padding:clamp(24px,7vh,64px) 21px 36px}
        header{display:flex;align-items:center;gap:10px;font-size:22px;font-weight:720;letter-spacing:-.8px}
        i{display:grid;place-items:center;height:26px;width:26px;border:2px solid currentColor;border-radius:50%}
        i:after{content:"";width:12px;height:12px;border-radius:50%;border:2px solid}
        article{margin:26px 0 16px;position:relative;overflow:hidden;background:#123a31;color:#f8fff9;border-radius:36px 36px 12px 12px;padding:28px 26px}
        .wave{position:absolute;border-radius:50%;width:300px;height:300px;border:1px solid #81ddaf77;right:-134px;top:-155px;
        box-shadow:0 0 0 18px #123a31,0 0 0 19px #81ddaf66,0 0 0 38px #123a31,0 0 0 39px #81ddaf55,0 0 0 58px #123a31,0 0 0 59px #81ddaf44}
        @media(prefers-reduced-motion:no-preference){.wave{animation:arrive 1s cubic-bezier(.18,.8,.26,1.15)}}
        @keyframes arrive{from{transform:scale(.35);opacity:0}}
        h1{position:relative;font-size:clamp(30px,8vw,38px);letter-spacing:-1.4px;line-height:1.1;max-width:8ch;margin:0 0 36px}
        small{display:block;font-size:12px;font-weight:640;letter-spacing:1.8px;text-transform:uppercase;color:#a3eacf}
        b{display:block;font-size:clamp(35px,11vw,50px);font-variant-numeric:tabular-nums;letter-spacing:.11em}
        button{display:block;width:100%;border:none;border-radius:14px 14px 32px 32px;padding:20px 10px;cursor:pointer;
        background:#adf2ce;color:#11382e;font:inherit;font-weight:700;font-size:19px}
        button:active{background:#86debd}button:focus-visible{outline:3px solid #173e36}
        p{margin:18px 6px}footer{border-top:1px solid #cadbd2;padding:16px 6px 0;margin-top:24px;color:#465f58;font-size:14px}
        </style></head><body><main>
        <header><i aria-hidden="true"></i>Twinwave</header>
        <article><div class="wave"></div><h1>$heading</h1><small>Confirmation code</small><b>$code</b></article>
        <form method="post" action="$path"><button type="submit">$button &#8594;</button></form>
        <p>Tap the button, then show this code to the sender. The transfer starts when they confirm it on their Pixel.</p>
        <p>$hint</p>
        <footer>One transfer over local Wi-Fi. This link uses unencrypted HTTP. Use a trusted network.</footer>
        </main></body></html>
        """.trimIndent()
    }
}
