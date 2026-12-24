/**
 * `fetch` that asks again when the server is busy or unreachable: a 5xx answer, 429, or no answer at all. Five tries, about
 * 30 seconds together. On 24 Dec 2026 `mirror-intact` failed on one "503 Backend.max_conn reached" from GitHub's file server.
 * A try that hears nothing for 20 seconds counts as no answer.
 * Any other answer (404 included) is given back at once, and so is the last one: the caller still fails on it.
 */
export async function fetchAgain(url, options, { tries = 5, waitMs = 2000, tryMs = 20000, fetchIt = fetch, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) } = {}) {
  for (let attempt = 1; ; attempt++) {
    let res = null
    let error = null
    try {
      res = await fetchIt(url, { ...options, signal: AbortSignal.timeout(tryMs) })
    } catch (e) {
      error = e
    }
    const busy = error !== null || res.status >= 500 || res.status === 429
    if (!busy || attempt >= tries) {
      if (error) throw error
      return res
    }
    console.log(`Asked again (${attempt} of ${tries - 1}): ${error ? error.message : res.status} for ${url}`)
    await sleep(waitMs * 2 ** (attempt - 1))
  }
}
