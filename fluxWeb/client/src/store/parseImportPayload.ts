import type {
  ImportedPluginConfig,
  StremioAddonConfig,
  TransferPayload,
} from '../types/flux';

export function parseAnyImportPayload(raw: unknown): TransferPayload {
  if (!raw || typeof raw !== 'object') {
    throw new Error('Import data must be a JSON object');
  }
  const obj = raw as Record<string, unknown>;

  // Support Android BackupRestore JSON ({ app: "flux-backup", entries: [...] })
  if (obj.app === 'flux-backup' && Array.isArray(obj.entries)) {
    const map = new Map<string, unknown>();
    for (const item of obj.entries) {
      if (item && typeof item === 'object' && typeof (item as { k?: string }).k === 'string') {
        map.set((item as { k: string }).k, (item as { v?: unknown }).v);
      }
    }
    const parseJsonStr = (k: string): unknown => {
      const v = map.get(k);
      if (typeof v !== 'string') return null;
      try {
        return JSON.parse(v);
      } catch {
        return null;
      }
    };

    const rawAddons = parseJsonStr('stremio_addons_v3') || parseJsonStr('stremio_addons_v2');
    const addons: StremioAddonConfig[] = Array.isArray(rawAddons)
      ? rawAddons
          .filter((a): a is Record<string, unknown> => Boolean(a && typeof a === 'object'))
          .map((a) => ({
            id: String(a.id || a.baseUrl || ''),
            name: String(a.name || 'Addon'),
            baseUrl: String(a.baseUrl || ''),
            manifestUrl: `${String(a.baseUrl || '').replace(/\/+$/, '')}/manifest.json${typeof a.querySuffix === 'string' ? a.querySuffix : ''}`,
            description: typeof a.description === 'string' ? a.description : '',
            logo: typeof a.logo === 'string' ? a.logo : null,
            enabled: a.enabled !== false,
            supportsMeta: Boolean(a.supportsMeta),
            supportsStreams: Boolean(a.supportsStreams),
            supportsSubtitles: Boolean(a.supportsSubtitles),
            catalogs: Array.isArray(a.catalogs) ? (a.catalogs as StremioAddonConfig['catalogs']) : [],
          }))
          .filter((a) => a.baseUrl)
      : [];

    const nuvioRaw = parseJsonStr('nuvio_plugins_v1');
    const csRaw = parseJsonStr('cloudstream_plugins_v1');
    const plugins: ImportedPluginConfig[] = [
      ...(Array.isArray(nuvioRaw)
        ? nuvioRaw
            .filter((p): p is Record<string, unknown> => Boolean(p && typeof p === 'object'))
            .map((p) => ({
              id: String(p.id || p.scriptUrl || ''),
              name: String(p.name || 'Plugin'),
              kind: 'nuvio' as const,
              repoName: typeof p.repoName === 'string' ? p.repoName : undefined,
              repoUrl: typeof p.repoUrl === 'string' ? p.repoUrl : undefined,
              url: String(p.scriptUrl || ''),
              enabled: Boolean(p.enabled),
              description: typeof p.description === 'string' ? p.description : '',
            }))
            .filter((p) => p.url)
        : []),
      ...(Array.isArray(csRaw)
        ? csRaw
            .filter((p): p is Record<string, unknown> => Boolean(p && typeof p === 'object'))
            .map((p) => ({
              id: String(p.id || p.pluginUrl || ''),
              name: String(p.name || 'Plugin'),
              kind: 'cloudstream' as const,
              repoName: typeof p.repoName === 'string' ? p.repoName : undefined,
              repoUrl: typeof p.repoUrl === 'string' ? p.repoUrl : undefined,
              url: String(p.pluginUrl || ''),
              enabled: Boolean(p.enabled),
              description: '',
              internalName: typeof p.internalName === 'string' ? p.internalName : undefined,
              language: typeof p.language === 'string' ? p.language : undefined,
            }))
            .filter((p) => p.url)
        : []),
    ];

    return {
      v: 2,
      addons,
      plugins,
      accounts: {
        realDebridKey: String(map.get('rd_api_key') || ''),
        torBoxKey: String(map.get('torbox_api_key') || ''),
        allDebridKey: String(map.get('alldebrid_api_key') || ''),
        premiumizeKey: String(map.get('premiumize_api_key') || ''),
        torrServeUrl: String(map.get('torrserve_url') || ''),
        tmdbApiKey: String(map.get('tmdb_api_key_v1') || ''),
        subdlApiKey: String(map.get('subdl_api_key') || ''),
        auddApiToken: String(map.get('audd_api_token_v1') || ''),
        traktUsername: String(map.get('trakt_username') || ''),
        traktAccessToken: String(map.get('trakt_access_token') || ''),
        traktRefreshToken: String(map.get('trakt_refresh_token') || ''),
        traktClientId: String(map.get('trakt_client_id') || ''),
        traktClientSecret: String(map.get('trakt_client_secret') || ''),
        simklClientId: String(map.get('simkl_client_id') || ''),
        simklAccessToken: String(map.get('simkl_access_token') || ''),
        anilistAccessToken: String(map.get('anilist_access_token') || ''),
        stremioCoreAuthKey: String(map.get('stremio_core_auth_key') || ''),
        stremioCoreEmail: String(map.get('stremio_core_email') || ''),
      },
      settings: {
        subtitleLang: String(map.get('preferred_subtitle_lang_v1') || 'en'),
        autoplay: map.get('auto_play_best') !== false,
        autoPlayNextEpisode: Boolean(map.get('auto_play_next_episode_v1')),
        streamIncludeText: String(map.get('stream_include_text_v1') || ''),
        streamExcludeText: String(map.get('stream_exclude_text_v1') || ''),
        defaultLanguage: String(map.get('default_language_v1') || 'en'),
        safeModeEnabled: Boolean(map.get('safe_mode_enabled_v1')),
        nuvioPluginsEnabled: map.get('nuvio_plugins_enabled') !== false,
        nuvioGroupByRepo: Boolean(map.get('nuvio_group_by_repo')),
        cloudStreamEnabled: Boolean(map.get('cloudstream_enabled')),
      },
    };
  }

  return obj as TransferPayload;
}
