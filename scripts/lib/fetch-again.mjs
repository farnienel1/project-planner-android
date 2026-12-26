/** Whether the file server has been given up on in this run. */
const theFileServer = { down: false }

/**
 * `fetch` that asks again when the server is busy or unreachable: a 5xx answer, 429, or no answer at all. Five tries, about
 * 30 seconds together. On 24 Dec 2026 `mirror-intact` failed on one "503 Backend.max_conn reached" from GitHub's file server.
 * A try that hears nothing for 20 seconds counts as no answer.
 * On 26 Dec 2026 the file server stayed busy for all five tries, so a file there (raw.githubusercontent.com) is then asked
 * for at GitHub's API: the same file of the same commit, by another door. The rest of the run goes straight to that door.
 * Any other answer (404 included) is given back at once, and so is the last one: the caller still fails on it.
 */
export async function fetchAgain(url, options, { tries = 5, waitMs = 2000, tryMs = 20000, fetchIt = fetch, sleep = (ms) => new Promise((r) => setTimeout(r, ms)), fileServer = theFileServer } = {}) {
  const other = apiDoor(url)
  const atTheApi = () => fetchAgain(other, { ...options, headers: { ...options?.headers, Accept: 'application/vnd.github.raw+json' } }, { tries, waitMs, tryMs, fetchIt, sleep })
  if (other && fileServer.down) return atTheApi()
  for (let attempt = 1; ; attempt++) {
    let res = null
    let error = null
    try {
      res = await fetchIt(url, { ...options, signal: AbortSignal.timeout(tryMs) })
    } catch (e) {
      error = e
    }
    const busy = error !== null || res.status >= 500 || res.status === 429
    if (!busy) return res
    if (attempt >= tries) {
      if (other) {
        fileServer.down = true
        console.log(`The file server is still busy (${error ? error.message : res.status}). Asking GitHub's API from now on: ${other}`)
        return atTheApi()
      }
      if (error) throw error
      return res
    }
    console.log(`Asked again (${attempt} of ${tries - 1}): ${error ? error.message : res.status} for ${url}`)
    await sleep(waitMs * 2 ** (attempt - 1))
  }
}

/** The same file at GitHub's API, for an address at the file server that names a full commit; null for any other address. */
export function apiDoor(url) {
  const m = /^https:\/\/raw\.githubusercontent\.com\/([^/]+)\/([^/]+)\/([0-9a-f]{40})\/([^?#]+)$/.exec(url)
  return m ? `https://api.github.com/repos/${m[1]}/${m[2]}/contents/${m[4]}?ref=${m[3]}` : null
}
