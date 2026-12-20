const TOKEN_KEY = 'simpmc-punish-token';
const PAGE_SIZE = 30;

const state = {
  mode: 'recent',
  query: '',
  status: '',
  types: [],
  paging: {
    beforeId: 0,
    page: 1,
    stack: [],
    canNext: false,
    lastId: 0
  }
};

const els = {
  serverName: document.querySelector('#server-name'),
  databaseLabel: document.querySelector('#database-label'),
  refreshButton: document.querySelector('#refresh-button'),
  searchInput: document.querySelector('#search-input'),
  searchButton: document.querySelector('#search-button'),
  statusFilter: document.querySelector('#status-filter'),
  typeFilter: document.querySelector('#type-filter'),
  filterButton: document.querySelector('#filter-button'),
  resetButton: document.querySelector('#reset-button'),
  tableTitle: document.querySelector('#table-title'),
  tableStatus: document.querySelector('#table-status'),
  body: document.querySelector('#punishment-body'),
  total: document.querySelector('#stat-total'),
  active: document.querySelector('#stat-active'),
  bans: document.querySelector('#stat-bans'),
  mutes: document.querySelector('#stat-mutes'),
  warnings: document.querySelector('#stat-warnings'),
  prevButton: document.querySelector('#prev-button'),
  nextButton: document.querySelector('#next-button'),
  pageStatus: document.querySelector('#page-status'),
  exportButton: document.querySelector('#export-button'),
  tokenInput: document.querySelector('#token-input'),
  tokenButton: document.querySelector('#token-button')
};

document.addEventListener('DOMContentLoaded', async () => {
  els.tokenInput.value = storedToken();
  els.refreshButton.addEventListener('click', refresh);
  els.searchButton.addEventListener('click', search);
  els.filterButton.addEventListener('click', applyFilters);
  els.resetButton.addEventListener('click', resetFilters);
  els.prevButton.addEventListener('click', previousPage);
  els.nextButton.addEventListener('click', nextPage);
  els.exportButton.addEventListener('click', exportCsv);
  els.tokenButton.addEventListener('click', saveToken);
  els.searchInput.addEventListener('keydown', event => {
    if (event.key === 'Enter') {
      search();
    }
  });
  els.tokenInput.addEventListener('keydown', event => {
    if (event.key === 'Enter') {
      saveToken();
    }
  });

  try {
    await loadConfig();
  } catch (error) {
    renderError(error);
    return;
  }
  await refresh();
});

function storedToken() {
  try {
    return sessionStorage.getItem(TOKEN_KEY) || '';
  } catch (ignored) {
    return '';
  }
}

function saveToken() {
  const value = els.tokenInput.value.trim();
  try {
    if (value) {
      sessionStorage.setItem(TOKEN_KEY, value);
    } else {
      sessionStorage.removeItem(TOKEN_KEY);
    }
  } catch (ignored) {
    // 隐私模式下 sessionStorage 可能不可用，此时令牌只对当前页面生效。
  }
  window.location.reload();
}

async function loadConfig() {
  const config = await request('/api/config');
  els.serverName.textContent = config.name || 'SimpMC-Punish 管理面板';
  document.title = els.serverName.textContent;
  setDatabaseLabel(`数据库: ${config.database || '未知'}`);
}

async function refresh() {
  els.refreshButton.disabled = true;
  try {
    await Promise.all([loadHealth(), loadStats(), loadPage()]);
  } finally {
    els.refreshButton.disabled = false;
  }
}

async function loadHealth() {
  try {
    const health = await request('/api/health');
    if (health.ok) {
      setDatabaseLabel(`数据库: ${health.database || '未知'} · 正常`);
    } else {
      setDatabaseLabel(`数据库: ${health.message || '异常'}`, true);
    }
  } catch (error) {
    setDatabaseLabel(`数据库: ${error.message}`, true);
  }
}

async function loadStats() {
  try {
    const stats = await request('/api/stats');
    els.total.textContent = number(stats.total);
    els.active.textContent = number(stats.active);
    els.bans.textContent = number(stats.bans);
    els.mutes.textContent = number(stats.mutes);
    els.warnings.textContent = number(stats.warnings);
  } catch (error) {
    for (const element of [els.total, els.active, els.bans, els.mutes, els.warnings]) {
      element.textContent = '-';
    }
    renderError(error);
  }
}

async function search() {
  const query = els.searchInput.value.trim();
  state.query = query;
  state.mode = query ? 'search' : 'recent';
  state.status = els.statusFilter.value;
  state.types = selectedTypes();
  resetPaging();
  await loadPage();
}

async function applyFilters() {
  state.status = els.statusFilter.value;
  state.types = selectedTypes();
  state.query = els.searchInput.value.trim();
  state.mode = state.query ? 'search' : 'recent';
  resetPaging();
  await loadPage();
}

async function resetFilters() {
  els.searchInput.value = '';
  els.statusFilter.value = '';
  els.typeFilter.selectedIndex = -1;
  state.query = '';
  state.status = '';
  state.types = [];
  state.mode = 'recent';
  resetPaging();
  await loadPage();
}

function selectedTypes() {
  return Array.from(els.typeFilter.selectedOptions)
    .map(option => option.value)
    .filter(value => value);
}

function resetPaging() {
  state.paging.beforeId = 0;
  state.paging.page = 1;
  state.paging.stack = [];
  state.paging.canNext = false;
  state.paging.lastId = 0;
}

function filterParams() {
  const params = new URLSearchParams();
  if (state.query) {
    params.set('query', state.query);
  }
  if (state.status) {
    params.set('status', state.status);
  }
  if (state.types.length) {
    params.set('type', state.types.join(','));
  }
  return params;
}

async function loadPage() {
  const filtersOnly = !state.query && (state.status || state.types.length);
  // 无关键字时用 recent（可按键集翻页）；有关键字或仅状态/类型筛选时用 search。
  const endpoint = state.mode === 'search' || filtersOnly
    ? '/api/punishments/search'
    : '/api/punishments/recent';
  const params = filterParams();
  params.set('limit', String(PAGE_SIZE));
  if (state.paging.beforeId > 0) {
    params.set('beforeId', String(state.paging.beforeId));
  }
  els.tableTitle.textContent = state.mode === 'search'
    ? `搜索结果: ${state.query || '（筛选）'}`
    : (filtersOnly ? '筛选结果' : '最近处罚');
  els.tableStatus.textContent = '正在加载...';
  els.prevButton.disabled = true;
  els.nextButton.disabled = true;
  renderLoading();
  try {
    const data = await request(`${endpoint}?${params.toString()}`);
    const records = data.punishments || [];
    state.paging.lastId = records.length ? Number(records[records.length - 1].id) || 0 : 0;
    state.paging.canNext = records.length === PAGE_SIZE && state.paging.lastId > 0;
    renderRecords(records);
    updatePager();
  } catch (error) {
    state.paging.canNext = false;
    updatePager();
    renderError(error);
  }
}

function updatePager() {
  els.prevButton.disabled = state.paging.stack.length === 0;
  els.nextButton.disabled = !state.paging.canNext;
  els.pageStatus.textContent = `第 ${state.paging.page} 页`;
}

async function previousPage() {
  if (!state.paging.stack.length) {
    return;
  }
  state.paging.beforeId = state.paging.stack.pop();
  state.paging.page = Math.max(1, state.paging.page - 1);
  await loadPage();
}

async function nextPage() {
  if (!state.paging.canNext) {
    return;
  }
  state.paging.stack.push(state.paging.beforeId);
  state.paging.beforeId = state.paging.lastId;
  state.paging.page += 1;
  await loadPage();
}

async function exportCsv() {
  const params = filterParams();
  params.set('format', 'csv');
  els.exportButton.disabled = true;
  try {
    const headers = {'Accept': 'text/csv'};
    const token = storedToken();
    if (token) {
      headers['Authorization'] = `Bearer ${token}`;
    }
    let response;
    try {
      response = await fetch(`/api/export?${params.toString()}`, {headers, cache: 'no-store'});
    } catch (ignored) {
      throw new ApiError('无法连接管理面板，请确认服务正在运行。', 0);
    }
    if (!response.ok) {
      throw new ApiError(await errorMessage(response), response.status);
    }
    const blob = await response.blob();
    const objectUrl = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = objectUrl;
    link.download = downloadName(response.headers.get('Content-Disposition'));
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(objectUrl);
    els.tableStatus.textContent = 'CSV 已开始下载';
  } catch (error) {
    renderError(error);
  } finally {
    els.exportButton.disabled = false;
  }
}

async function errorMessage(response) {
  if (response.status === 401) {
    return '需要访问令牌：请在右上角输入 web.auth-token 配置的令牌并保存。';
  }
  if (response.status === 429) {
    return '请求过于频繁，请稍后再试。';
  }
  try {
    const payload = await response.json();
    if (payload && payload.message) {
      return payload.message;
    }
  } catch (ignored) {
    // 非 JSON 响应，使用通用提示。
  }
  return `请求失败（HTTP ${response.status}）`;
}

function downloadName(contentDisposition) {
  if (!contentDisposition) {
    return 'punishments.csv';
  }
  const match = /filename="([^"]+)"/.exec(contentDisposition);
  return match ? match[1] : 'punishments.csv';
}

async function request(url) {
  const headers = {'Accept': 'application/json'};
  const token = storedToken();
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  let response;
  try {
    response = await fetch(url, {headers, cache: 'no-store'});
  } catch (ignored) {
    throw new ApiError('无法连接管理面板，请确认服务正在运行。', 0);
  }
  let payload = null;
  try {
    payload = await response.json();
  } catch (ignored) {
    payload = null;
  }
  if (response.status === 401) {
    throw new ApiError('需要访问令牌：请在右上角输入 web.auth-token 配置的令牌并保存。', 401);
  }
  if (response.status === 429) {
    throw new ApiError('请求过于频繁，请稍后再试。', 429);
  }
  if (!response.ok || (payload && payload.error)) {
    const message = payload && payload.message ? payload.message : `请求失败（HTTP ${response.status}）`;
    throw new ApiError(message, response.status);
  }
  return payload || {};
}

function setDatabaseLabel(text, isError = false) {
  els.databaseLabel.textContent = text;
  els.databaseLabel.classList.toggle('error', isError);
}

function renderLoading() {
  els.body.innerHTML = '<tr><td colspan="8" class="empty">正在加载...</td></tr>';
}

function renderError(error) {
  if (error.status === 401) {
    els.tableStatus.textContent = '需要访问令牌';
    els.tokenInput.focus();
  } else if (error.status === 429) {
    els.tableStatus.textContent = '已被限流';
  } else {
    els.tableStatus.textContent = '加载失败';
  }
  els.body.innerHTML = `<tr><td colspan="8" class="empty error">${escapeHtml(error.message)}</td></tr>`;
}

function renderRecords(records) {
  els.tableStatus.textContent = `${records.length} 条记录`;
  if (!records.length) {
    els.body.innerHTML = '<tr><td colspan="8" class="empty">没有找到处罚记录。</td></tr>';
    return;
  }
  els.body.innerHTML = records.map(record => `
    <tr>
      <td>#${escapeHtml(record.id)}</td>
      <td>
        <strong>${escapeHtml(record.targetName || '未知玩家')}</strong>
        <small>${escapeHtml(record.targetUuid || '')}</small>
        ${record.targetIp ? `<small>IP: ${escapeHtml(record.targetIp)}</small>` : ''}
      </td>
      <td><span class="type ${escapeHtml(record.type || '')}">${escapeHtml(record.typeName || record.type || '未知')}</span></td>
      <td>${statusBadge(record)}</td>
      <td>${escapeHtml(record.reason || '未填写原因')}</td>
      <td>${escapeHtml(record.staffName || '控制台')}</td>
      <td>${formatTime(record.createdAt)}</td>
      <td>${record.expiresAt ? formatTime(record.expiresAt) : '永久'}</td>
    </tr>
  `).join('');
}

function statusBadge(record) {
  if (record.expired) {
    return '<span class="badge expired">已过期</span>';
  }
  if (record.active) {
    return '<span class="badge active">生效中</span>';
  }
  return '<span class="badge removed">已移除</span>';
}

function formatTime(value) {
  if (!value) {
    return '-';
  }
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  }).format(new Date(value));
}

function number(value) {
  return Number(value || 0).toLocaleString('zh-CN');
}

function escapeHtml(value) {
  return String(value)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#039;');
}

class ApiError extends Error {
  constructor(message, status) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}