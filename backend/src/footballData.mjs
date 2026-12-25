import { validatePublicHttpsUrl } from './validation.mjs';

export const FOOTBALL_COMPETITIONS = Object.freeze([
  Object.freeze({ code: 'PL', name: 'Premier League', area: 'England' }),
  Object.freeze({ code: 'PD', name: 'La Liga', area: 'Spain' }),
  Object.freeze({ code: 'CL', name: 'UEFA Champions League', area: 'Europe' }),
  Object.freeze({ code: 'SA', name: 'Serie A', area: 'Italy' }),
  Object.freeze({ code: 'BL1', name: 'Bundesliga', area: 'Germany' }),
  Object.freeze({ code: 'FL1', name: 'Ligue 1', area: 'France' }),
]);

const ALLOWED_COMPETITION_CODES = new Set(FOOTBALL_COMPETITIONS.map((c) => c.code));
const ALLOWED_MATCH_STATUSES = new Set([
  'SCHEDULED',
  'TIMED',
  'IN_PLAY',
  'PAUSED',
  'LIVE',
  'FINISHED',
]);

function normalizeCompetitionCode(raw) {
  const code = String(raw || '').trim().toUpperCase();
  if (!ALLOWED_COMPETITION_CODES.has(code)) {
    return null;
  }
  return code;
}

function normalizeMatchStatus(raw) {
  if (raw === undefined || raw === null || String(raw).trim() === '') return '';
  const status = String(raw).trim().toUpperCase();
  return ALLOWED_MATCH_STATUSES.has(status) ? status : null;
}

function safeCrestUrl(raw) {
  const clean = String(raw || '').trim();
  if (!clean) return '';
  return validatePublicHttpsUrl(clean) || '';
}

function toSafeInt(value, fallback = 0) {
  const num = Number(value);
  return Number.isFinite(num) ? Math.trunc(num) : fallback;
}

function toNullableScore(value) {
  if (value === null || value === undefined) return null;
  const num = Number(value);
  return Number.isFinite(num) && num >= 0 ? Math.trunc(num) : null;
}

function createShortTtlCache({ ttlMs = 60_000, maxEntries = 40, now = () => Date.now() } = {}) {
  const entries = new Map();
  return {
    get(key) {
      const entry = entries.get(key);
      if (!entry) return null;
      if (now() - entry.cachedAtMs >= ttlMs) {
        entries.delete(key);
        return null;
      }
      return entry.value;
    },
    set(key, value) {
      if (entries.size >= maxEntries) {
        const oldest = entries.keys().next().value;
        if (oldest !== undefined) entries.delete(oldest);
      }
      entries.set(key, { cachedAtMs: now(), value });
    },
  };
}

export function normalizeStandingsResponse(raw, competitionCode) {
  const competition = FOOTBALL_COMPETITIONS.find((c) => c.code === competitionCode) || {
    code: competitionCode,
    name: String(raw?.competition?.name || competitionCode),
    area: String(raw?.area?.name || ''),
  };
  const standingsList = Array.isArray(raw?.standings) ? raw.standings : [];
  const totalTable =
    standingsList.find((s) => String(s?.type || '').toUpperCase() === 'TOTAL') ||
    standingsList[0] ||
    null;
  const rawRows = Array.isArray(totalTable?.table) ? totalTable.table : [];

  const table = rawRows
    .map((row) => {
      const team = row?.team || {};
      const teamName = String(team?.name || '').trim();
      if (!teamName) return null;
      return {
        position: Math.max(1, toSafeInt(row?.position, 1)),
        teamId: toSafeInt(team?.id, 0),
        teamName,
        shortName: String(team?.shortName || teamName).trim(),
        tla: String(team?.tla || '').trim().toUpperCase().slice(0, 4),
        crestUrl: safeCrestUrl(team?.crest),
        played: Math.max(0, toSafeInt(row?.playedGames, 0)),
        won: Math.max(0, toSafeInt(row?.won, 0)),
        draw: Math.max(0, toSafeInt(row?.draw, 0)),
        lost: Math.max(0, toSafeInt(row?.lost, 0)),
        goalsFor: Math.max(0, toSafeInt(row?.goalsFor, 0)),
        goalsAgainst: Math.max(0, toSafeInt(row?.goalsAgainst, 0)),
        goalDifference: toSafeInt(row?.goalDifference, 0),
        points: Math.max(0, toSafeInt(row?.points, 0)),
      };
    })
    .filter(Boolean);

  return {
    competition: {
      code: competition.code,
      name: String(raw?.competition?.name || competition.name),
      area: String(raw?.area?.name || competition.area),
    },
    season: String(raw?.season?.startDate || '').slice(0, 4),
    matchday: toNullableScore(raw?.season?.currentMatchday),
    table,
    source: 'football-data.org',
  };
}

export function normalizeMatchesResponse(raw, competitionCode, statusFilter = '') {
  const competition = FOOTBALL_COMPETITIONS.find((c) => c.code === competitionCode) || {
    code: competitionCode,
    name: String(raw?.competition?.name || competitionCode),
    area: String(raw?.area?.name || ''),
  };
  const rawMatches = Array.isArray(raw?.matches) ? raw.matches : [];
  const matches = rawMatches
    .map((m) => {
      const id = toSafeInt(m?.id, 0);
      const homeName = String(m?.homeTeam?.shortName || m?.homeTeam?.name || '').trim();
      const awayName = String(m?.awayTeam?.shortName || m?.awayTeam?.name || '').trim();
      if (!homeName || !awayName) return null;
      const fullTime = m?.score?.fullTime || {};
      const regularTime = m?.score?.regularTime || {};
      const homeScore = toNullableScore(fullTime.home ?? regularTime.home);
      const awayScore = toNullableScore(fullTime.away ?? regularTime.away);
      return {
        matchId: id,
        utcDate: String(m?.utcDate || '').trim(),
        status: String(m?.status || 'SCHEDULED').trim().toUpperCase(),
        matchday: toNullableScore(m?.matchday),
        stage: String(m?.stage || '').trim(),
        homeTeam: homeName,
        homeTla: String(m?.homeTeam?.tla || '').trim().toUpperCase().slice(0, 4),
        homeCrestUrl: safeCrestUrl(m?.homeTeam?.crest),
        awayTeam: awayName,
        awayTla: String(m?.awayTeam?.tla || '').trim().toUpperCase().slice(0, 4),
        awayCrestUrl: safeCrestUrl(m?.awayTeam?.crest),
        homeScore,
        awayScore,
        winner: String(m?.score?.winner || '').trim().toUpperCase(),
      };
    })
    .filter(Boolean)
    .slice(0, 40);

  return {
    competition: {
      code: competition.code,
      name: String(raw?.competition?.name || competition.name),
      area: String(raw?.area?.name || competition.area),
    },
    statusFilter,
    matches,
    source: 'football-data.org',
  };
}

/**
 * Proxies live football fixtures, results, and standings from football-data.org v4.
 * Keeps `FOOTBALL_DATA_API_KEY` strictly server-side and never fabricates matches or tables.
 */
export function createFootballDataClient({
  config,
  fetchImpl = globalThis.fetch,
  timeoutMs = 15_000,
  now = () => Date.now(),
  cacheTtlMs = 60_000,
} = {}) {
  const apiKey = String(config?.apiKey || '').trim();
  const baseUrl = String(config?.baseUrl || 'https://api.football-data.org/v4')
    .trim()
    .replace(/\/+$/, '');
  const isConfigured = Boolean(apiKey);
  const cache = createShortTtlCache({ ttlMs: cacheTtlMs, maxEntries: 40, now });

  async function requestJson(apiPath) {
    if (!isConfigured) {
      const err = new Error(
        'FOOTBALL_DATA_API_KEY is not configured on the backend server. Add a free key from football-data.org at /setup.'
      );
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetchImpl(`${baseUrl}${apiPath}`, {
        method: 'GET',
        signal: controller.signal,
        headers: {
          'X-Auth-Token': apiKey,
          Accept: 'application/json',
        },
      });
      const text = await response.text();
      let data = null;
      try {
        data = text ? JSON.parse(text) : null;
      } catch {
        data = null;
      }
      if (!response.ok) {
        const providerMsg = String(data?.message || data?.error || '').trim();
        const err = new Error(
          providerMsg || `Football data provider failed (HTTP ${response.status}).`
        );
        err.statusCode =
          response.status === 429
            ? 429
            : response.status === 404
              ? 404
              : response.status === 403 || response.status === 401
                ? 502
                : 502;
        throw err;
      }
      return data;
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('Football data request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  async function getStandings(rawCompetitionCode) {
    const code = normalizeCompetitionCode(rawCompetitionCode);
    if (!code) {
      const err = new Error(
        `Unsupported competition code. Allowed: ${FOOTBALL_COMPETITIONS.map((c) => c.code).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const cacheKey = `standings:${code}`;
    const cached = cache.get(cacheKey);
    if (cached) {
      return { ...cached, cached: true };
    }
    const raw = await requestJson(`/competitions/${encodeURIComponent(code)}/standings`);
    const normalized = normalizeStandingsResponse(raw, code);
    cache.set(cacheKey, normalized);
    return { ...normalized, cached: false };
  }

  async function getMatches(rawCompetitionCode, { status = '' } = {}) {
    const code = normalizeCompetitionCode(rawCompetitionCode);
    if (!code) {
      const err = new Error(
        `Unsupported competition code. Allowed: ${FOOTBALL_COMPETITIONS.map((c) => c.code).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const normalizedStatus = normalizeMatchStatus(status);
    if (normalizedStatus === null) {
      const err = new Error(
        `Unsupported match status. Allowed: ${Array.from(ALLOWED_MATCH_STATUSES).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const cacheKey = `matches:${code}:${normalizedStatus}`;
    const cached = cache.get(cacheKey);
    if (cached) {
      return { ...cached, cached: true };
    }
    const query = normalizedStatus
      ? `?status=${encodeURIComponent(normalizedStatus)}`
      : '';
    const raw = await requestJson(`/competitions/${encodeURIComponent(code)}/matches${query}`);
    const normalized = normalizeMatchesResponse(raw, code, normalizedStatus);
    cache.set(cacheKey, normalized);
    return { ...normalized, cached: false };
  }

  return {
    isConfigured,
    competitions: FOOTBALL_COMPETITIONS,
    getStandings,
    getMatches,
  };
}
