// Real archive and websocket checks are opt-in. Mocha's two-second default is too short.
config.client = config.client || {};
config.client.mocha = Object.assign({}, config.client.mocha, { timeout: 110000 });
config.browserNoActivityTimeout = 120000;
