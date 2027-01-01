const find = selector => document.querySelector(selector);
const cards = new Map();
const status = find('#status');
const message = find('#message');
const rate = find('#rate');
const strategy = find('#strategy');
let queue = Promise.resolve();

function updateInput(input, value) {
  if (document.activeElement !== input) input.value = value;
}

function createCard(name) {
  const card = find('#backend').content.firstElementChild.cloneNode(true);
  const delay = card.querySelector('input');
  const toggle = card.querySelector('button');
  delay.setAttribute('aria-label', 'Backend ' + name + ' delay in milliseconds');
  delay.onchange = () => changeNumber(delay, 'delay', name + ' ');
  toggle.onclick = () => command(toggle.dataset.action, name);
  find('#backends').append(card);
  cards.set(name, card);
  return card;
}

function render(state) {
  const total = state.backends.reduce((sum, b) => sum + b.selections, 0);
  status.textContent = state.resetting ? 'Draining before reset' : state.running ? 'Running' : 'Paused';
  status.classList.toggle('running', state.running);
  find('#pending').textContent = state.pending + ' outstanding';
  find('#port').textContent = 'localhost:' + state.proxyPort;
  find('#total').textContent = total + ' selections';
  updateInput(rate, state.rate);
  if (strategy.value !== state.strategy) strategy.value = state.strategy;
  document.querySelectorAll('button, input, select').forEach(control => {
    control.disabled = state.resetting;
  });
  find('[data-action=start]').disabled = state.running || state.resetting;
  find('[data-action=pause]').disabled = !state.running;

  for (const backend of state.backends) {
    const card = cards.get(backend.name) || createCard(backend.name);
    const field = key => card.querySelector('.' + key);
    const share = total ? 100 * backend.selections / total : 0;
    field('name').textContent = 'Backend ' + backend.name;
    field('address').textContent = ':' + backend.port;
    field('online').textContent = backend.online ? 'Online' : 'Stopped';
    field('online').classList.toggle('live', backend.online);
    field('share').textContent = share.toFixed(1) + '%';
    field('bar').style.width = share + '%';
    field('selections').textContent = backend.selections + ' selections';
    field('throughput').textContent = backend.throughput.toFixed(1) + ' req/s';
    for (const key of ['active', 'responses', 'errors', 'failures']) {
      field(key).textContent = backend[key];
    }
    for (const key of ['errors', 'failures']) {
      field(key).classList.toggle('alert', backend[key] > 0);
    }
    for (const key of ['p50', 'p95', 'p99']) {
      field(key).textContent = backend.throughput ? backend[key].toFixed(1) + ' ms' : '–';
    }
    updateInput(card.querySelector('input'), backend.delay);
    const toggle = field('toggle');
    toggle.dataset.action = backend.online ? 'stop' : 'restart';
    toggle.textContent = backend.online ? 'Stop' : 'Restart';
    toggle.setAttribute('aria-label', toggle.textContent + ' backend ' + backend.name);
  }
}

// Serialize commands and polls so a stale poll cannot overwrite a newer command.
function command(action, value = '') {
  queue = queue.then(async () => {
    try {
      const response = await fetch('/api/' + action, action === 'state' ? {} : {
        method: 'POST', headers: {'X-Dashboard': '1'}, body: value
      });
      if (!response.ok) throw new Error(await response.text());
      render(await response.json());
      if (action !== 'state' || message.dataset.source === 'state') message.hidden = true;
    } catch (error) {
      message.textContent = error.message;
      message.dataset.source = action;
      message.hidden = false;
      if (action === 'state') status.textContent = 'Disconnected';
    }
  });
  return queue;
}

function changeNumber(input, action, prefix = '') {
  if (!input.value || !input.reportValidity()) return;
  command(action, prefix + input.value);
}

rate.onchange = () => changeNumber(rate, 'rate');
strategy.onchange = () => command('strategy', strategy.value);
document.querySelectorAll('[data-action]').forEach(button => {
  button.onclick = () => command(button.dataset.action);
});

async function poll() {
  await command('state');
  setTimeout(poll, 500);
}
poll();
