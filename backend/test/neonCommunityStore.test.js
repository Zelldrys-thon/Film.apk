const test = require('node:test');
const assert = require('node:assert/strict');
const community = require('../src/analytics/neonCommunityStore');

test('community reviews support spoiler flag, profanity filter, rate limit, and like toggle', async () => {
  community.__resetMemoryForTests();

  const created = await community.createReview({
    movie_id: 'm_101',
    movie_title: 'Spider-Man Test',
    user_id: 'dev_u1',
    user_name: 'Zelldrys',
    rating: 5,
    comment: 'Film keren tapi endingnya anjing bikin kaget!',
    is_spoiler: true
  });
  assert.equal(created.success, true);
  assert.equal(created.review.is_spoiler, true);
  assert.ok(!created.review.comment.toLowerCase().includes('anjing'));
  assert.ok(created.review.comment.includes('***'));

  // Rate limit blocks immediate duplicate spam from same device
  const spam = await community.createReview({
    movie_id: 'm_101',
    movie_title: 'Spider-Man Test',
    user_id: 'dev_u1',
    user_name: 'Zelldrys',
    rating: 4,
    comment: 'Spam lagi'
  });
  assert.equal(spam.success, false);
  assert.equal(spam.statusCode, 429);

  // Like toggle increments then decrements
  const like1 = await community.toggleReviewLike(created.review.id, 'dev_u2');
  assert.equal(like1.liked, true);
  assert.equal(like1.likes_count, 1);

  const like2 = await community.toggleReviewLike(created.review.id, 'dev_u2');
  assert.equal(like2.liked, false);
  assert.equal(like2.likes_count, 0);

  const list = await community.listMovieReviews('m_101');
  assert.equal(list.total, 1);
  assert.equal(list.average_rating, 5);

  const feed = await community.listRecentFeed(10);
  assert.equal(feed.length, 1);
  assert.equal(feed[0].movie_title, 'Spider-Man Test');
});

test('movie request and broken link report lifecycle works', async () => {
  community.__resetMemoryForTests();

  const reqRes = await community.createMovieRequest({
    type: 'REQUEST',
    movie_title: 'Frozen 3',
    note: 'Tolong tambahkan Sub Indo',
    user_name: 'Budi',
    device_id: 'dev_req_1'
  });
  assert.equal(reqRes.success, true);
  assert.equal(reqRes.request.status, 'OPEN');

  const list = await community.listRequests();
  assert.equal(list.length, 1);
  assert.equal(list[0].movie_title, 'Frozen 3');

  const resolved = await community.resolveRequest(reqRes.request.id, 'RESOLVED');
  assert.equal(resolved.success, true);
  assert.equal(resolved.status, 'RESOLVED');
});
