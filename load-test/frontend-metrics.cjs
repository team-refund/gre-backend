const { createServer } = require('node:http');
const { monitorEventLoopDelay } = require('node:perf_hooks');

const eventLoopDelay = monitorEventLoopDelay({ resolution: 20 });
eventLoopDelay.enable();

function collectMetrics() {
  const { rss, heapUsed, heapTotal } = process.memoryUsage();
  const { user, system } = process.cpuUsage();
  const metrics = [
    ['process_resident_memory_bytes', 'gauge', rss],
    ['nodejs_heap_size_used_bytes', 'gauge', heapUsed],
    ['nodejs_heap_size_total_bytes', 'gauge', heapTotal],
    ['process_cpu_seconds_total', 'counter', (user + system) / 1e6],
    ['nodejs_event_loop_delay_p95_seconds', 'gauge', eventLoopDelay.percentile(95) / 1e9],
  ];
  eventLoopDelay.reset();
  return metrics.map(([name, type, value]) => `# TYPE ${name} ${type}\n${name} ${value}\n`).join('');
}

createServer((request, response) => {
  if (request.method !== 'GET' || request.url !== '/metrics') {
    response.writeHead(404).end();
    return;
  }
  response.writeHead(200, { 'Content-Type': 'text/plain; version=0.0.4; charset=utf-8' });
  response.end(collectMetrics());
}).listen(9092, '0.0.0.0').unref();
