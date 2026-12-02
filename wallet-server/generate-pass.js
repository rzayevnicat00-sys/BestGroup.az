const { generateWalletPassUrl, findServiceAccountKeyFile, ISSUER_ID, CLASS_ID } = require('./wallet-service');

async function main() {
  console.log('--- BestGroup.az Google Wallet Pass Generator ---');
  console.log(`Emitent ID: ${ISSUER_ID}`);
  console.log(`Class ID:   ${CLASS_ID}\n`);

  const keyInfo = findServiceAccountKeyFile();
  if (!keyInfo) {
    console.error('❌ XƏTA: service-account.json faylı tapılmadı!');
    console.error('Zəhmət olmasa "service-account.json" və ya "gen-lang-client-0453632710-51cb817bbc80.json"');
    console.error('faylını "wallet-server" qovluğuna qoyun və yenidən cəhd edin.\n');
    process.exit(1);
  }

  console.log(`✅ Açar faylı tapıldı: ${keyInfo.filePath}`);
  console.log(`📧 Client Email: ${keyInfo.data.client_email}\n`);

  // Parse command line arguments or use defaults requested by the user
  const args = process.argv.slice(2);
  const customerName = args[0] || 'Elmar Abdullayev';
  const balance = args[1] || '10.00 ₼';
  const barcode = args[2] || 'BG-BG-1NRDL';
  const tier = args[3] || 'Standard';

  console.log('Müştəri məlumatları:');
  console.log(`- Ad:      ${customerName}`);
  console.log(`- Balans:  ${balance}`);
  console.log(`- Barkod:  ${barcode}`);
  console.log(`- Səviyyə: ${tier}\n`);

  try {
    const result = await generateWalletPassUrl({
      customerName,
      balance,
      barcode,
      tier,
      referralCode: barcode.replace(/^BG-/, ''),
    });

    console.log('========================================================================');
    console.log('🎉 RƏSMİ GOOGLE WALLET SAXLAMA LİNKİ (saveUrl):');
    console.log('========================================================================');
    console.log(result.saveUrl);
    console.log('========================================================================\n');
    console.log(`Loyalty Object ID: ${result.objectId}`);
    console.log('\nQeyd: Bu linki brauzerdə və ya Android telefonunda açdıqda, kart birbaşa');
    console.log('və xətasız şəkildə Google Wallet tətbiqinizə əlavə olunacaq!');
  } catch (error) {
    console.error('❌ Xəta baş verdi:', error.message);
    process.exit(1);
  }
}

main();
