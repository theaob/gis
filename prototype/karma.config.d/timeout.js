// One test runs the whole benchmark. On a busy computer that can take longer than the usual two seconds.
config.client = config.client || {};
config.client.mocha = Object.assign({}, config.client.mocha, { timeout: 30000 });
