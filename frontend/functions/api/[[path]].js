/**
 * Cloudflare Pages Function: proxies all /api/* requests on the same origin
 * to the Spring Boot backend (BACKEND_URL) so host-scoped session (JSESSIONID)
 * and CSRF (XSRF-TOKEN) cookies work without cross-site restrictions.
 */
export async function onRequest(context) {
  const { request, env } = context;
  const backendBase = String(env.BACKEND_URL || '').trim().replace(/\/+$/, '');

  if (!backendBase) {
    return new Response(
      JSON.stringify({
        type: 'about:blank',
        title: 'Service Unavailable',
        status: 503,
        detail: 'BACKEND_URL environment variable is not configured on Cloudflare Pages.',
        code: 'PROXY_NOT_CONFIGURED',
      }),
      {
        status: 503,
        headers: { 'Content-Type': 'application/json' },
      }
    );
  }

  const incomingUrl = new URL(request.url);
  const targetUrl = `${backendBase}${incomingUrl.pathname}${incomingUrl.search}`;

  const headers = new Headers(request.headers);
  headers.delete('host');
  headers.delete('x-forwarded-host');
  headers.delete('x-forwarded-port');
  headers.delete('x-forwarded-prefix');
  headers.delete('forwarded');

  const clientIp = request.headers.get('cf-connecting-ip');
  if (clientIp) {
    headers.set('x-forwarded-for', clientIp);
  }
  headers.set('x-forwarded-proto', 'https');

  const hasBody = request.method !== 'GET' && request.method !== 'HEAD';

  try {
    const upstreamResponse = await fetch(targetUrl, {
      method: request.method,
      headers,
      body: hasBody ? request.body : undefined,
      redirect: 'manual',
    });

    return new Response(upstreamResponse.body, {
      status: upstreamResponse.status,
      statusText: upstreamResponse.statusText,
      headers: upstreamResponse.headers,
    });
  } catch (err) {
    return new Response(
      JSON.stringify({
        type: 'about:blank',
        title: 'Bad Gateway',
        status: 502,
        detail: 'Unable to reach backend service.',
        code: 'UPSTREAM_UNREACHABLE',
      }),
      {
        status: 502,
        headers: { 'Content-Type': 'application/json' },
      }
    );
  }
}
