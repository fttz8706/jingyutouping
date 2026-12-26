const { chromium, webkit } = require('playwright-core');

module.exports = function launchBrowser() {
  switch (process.env.JINGYU_BROWSER || 'chromium') {
    case 'chromium':
      return chromium.launch({executablePath:process.env.CHROME, args:['--no-sandbox','--disable-dev-shm-usage']});
    case 'webkit':
      return webkit.launch({executablePath:process.env.WEBKIT});
    default:
      throw new Error('JINGYU_BROWSER must be chromium or webkit');
  }
};
