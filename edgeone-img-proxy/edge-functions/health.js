export function onRequest(context) {
  const request = context && context.request;
  const method = request && request.method ? request.method.toUpperCase() : 'GET';
  if (method !== 'GET' && method !== 'HEAD') {
    return new Response(JSON.stringify({ error: 'Method Not Allowed' }), {
      status: 405,
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        Allow: 'GET, HEAD'
      }
    });
  }

  const env = (context && context.env) || {};
  const configured = typeof env.HMAC_SECRET === 'string' && env.HMAC_SECRET.trim().length > 0;
  const relayEnabled = typeof env.RELAY_URL === 'string' && env.RELAY_URL.trim().length > 0;

  return new Response(
    method === 'HEAD'
      ? null
      : JSON.stringify({
          ok: true,
          service: 'rss-edgeone-img-proxy',
          configured,
          relayEnabled
        }),
    {
      status: 200,
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': 'no-store'
      }
    }
  );
}

export default onRequest;
